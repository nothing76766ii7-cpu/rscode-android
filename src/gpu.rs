//! Android native window ownership is restricted to a single Java HandlerThread.
use jni::{
    JNIEnv,
    objects::{JByteArray, JClass, JObject},
    sys::{jint, jintArray},
};
use rscode_android_window::NativeWindow;
use std::cell::RefCell;
use wgpu as g;
struct Renderer {
    surface: g::Surface<'static>,
    device: g::Device,
    queue: g::Queue,
    config: g::SurfaceConfiguration,
}
thread_local! {static RENDERER:RefCell<Option<Renderer>>=const{RefCell::new(None)};}
impl Renderer {
    async fn create(window: NativeWindow, w: u32, h: u32) -> Option<Self> {
        let instance = g::Instance::new(&g::InstanceDescriptor {
            backends: g::Backends::VULKAN | g::Backends::GL,
            ..Default::default()
        });
        // WGPU owns the NDK reference until its surface is dropped.
        let surface = instance.create_surface(window).ok()?;
        let adapter = instance
            .request_adapter(&g::RequestAdapterOptions {
                compatible_surface: Some(&surface),
                power_preference: g::PowerPreference::LowPower,
                force_fallback_adapter: false,
            })
            .await?;
        let caps = surface.get_capabilities(&adapter);
        if !caps.usages.contains(g::TextureUsages::COPY_DST) {
            return None;
        }
        let mut config = surface.get_default_config(&adapter, w, h)?;
        config.format = caps.formats.into_iter().find(|f| {
            matches!(
                f,
                g::TextureFormat::Rgba8Unorm
                    | g::TextureFormat::Rgba8UnormSrgb
                    | g::TextureFormat::Bgra8Unorm
                    | g::TextureFormat::Bgra8UnormSrgb
            )
        })?;
        config.usage |= g::TextureUsages::COPY_DST;
        let (device, queue) = adapter
            .request_device(
                &g::DeviceDescriptor {
                    required_limits: g::Limits::downlevel_defaults()
                        .using_resolution(adapter.limits()),
                    ..Default::default()
                },
                None,
            )
            .await
            .ok()?;
        surface.configure(&device, &config);
        Some(Self {
            surface,
            device,
            queue,
            config,
        })
    }
    fn present(&self, mut pixels: Vec<u8>) -> Option<()> {
        let c = &self.config;
        if matches!(
            c.format,
            g::TextureFormat::Bgra8Unorm | g::TextureFormat::Bgra8UnormSrgb
        ) {
            for p in pixels.chunks_exact_mut(4) {
                p.swap(0, 2);
            }
        }
        let frame = self.surface.get_current_texture().ok()?;
        self.queue.write_texture(
            frame.texture.as_image_copy(),
            &pixels,
            g::TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(c.width * 4),
                rows_per_image: Some(c.height),
            },
            g::Extent3d {
                width: c.width,
                height: c.height,
                depth_or_array_layers: 1,
            },
        );
        self.queue.submit([]);
        let _ = self.device.poll(g::Maintain::Poll);
        frame.present();
        Some(())
    }
}
// Null Surface detaches. A changed TextureView size creates a new swapchain.
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_rscode_mobile_Overview_attach(
    mut env: JNIEnv,
    _: JClass,
    surface: JObject,
    w: jint,
    h: jint,
) -> jint {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        RENDERER.with(|r| r.replace(None));
        if surface.is_null() || !(1..=512).contains(&w) || !(1..=8192).contains(&h) {
            return 0;
        }
        let Ok(Some(window)) = NativeWindow::from_surface(&mut env, &surface) else {
            return 0;
        };
        let r = pollster::block_on(Renderer::create(window, w as u32, h as u32));
        let ok = r.is_some();
        RENDERER.with(|cell| cell.replace(r));
        ok as i32
    }))
    .unwrap_or(0)
}
// Empty result denotes a presented frame; if the driver cannot present, return ARGB to Android.
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_rscode_mobile_Overview_drawMap(
    env: JNIEnv,
    _: JClass,
    bytes: JByteArray,
    w: jint,
    h: jint,
) -> jintArray {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> Option<jintArray> {
        if !(1..=512).contains(&w) || !(1..=8192).contains(&h) {
            return None;
        }
        let data = env.convert_byte_array(bytes).ok()?;
        let text = std::str::from_utf8(&data).ok()?;
        let pixels = || crate::map_image::pixels(text, w as usize, h as usize);
        let done = RENDERER.with(|r| {
            r.borrow()
                .as_ref()
                .filter(|r| r.config.width == w as u32 && r.config.height == h as u32)
                .and_then(|r| r.present(pixels()))
        });
        let argb: Vec<i32> = if done.is_some() {
            Vec::new()
        } else {
            pixels()
                .chunks_exact(4)
                .map(|p| i32::from_be_bytes([p[3], p[0], p[1], p[2]]))
                .collect()
        };
        let out = env.new_int_array(argb.len() as i32).ok()?;
        env.set_int_array_region(&out, 0, &argb).ok()?;
        Some(out.into_raw())
    }))
    .ok()
    .flatten()
    .unwrap_or(std::ptr::null_mut())
}

// Hardware probe: run separately on Android; not part of the deterministic suite.
#[cfg(test)]
#[test]
#[ignore = "requires a hardware adapter"]
fn offscreen_readback() {
    let instance = g::Instance::new(&g::InstanceDescriptor {
        backends: g::Backends::VULKAN | g::Backends::GL,
        ..Default::default()
    });
    let adapter =
        pollster::block_on(instance.request_adapter(&g::RequestAdapterOptions::default()))
            .expect("adapter unavailable");
    println!("GPU {:?}", adapter.get_info());
    let (device, queue) = pollster::block_on(adapter.request_device(
        &g::DeviceDescriptor {
            required_limits: g::Limits::downlevel_defaults(),
            ..Default::default()
        },
        None,
    ))
    .unwrap();
    let extent = g::Extent3d {
        width: 64,
        height: 128,
        depth_or_array_layers: 1,
    };
    let texture = device.create_texture(&g::TextureDescriptor {
        label: Some("overview"),
        size: extent,
        mip_level_count: 1,
        sample_count: 1,
        dimension: g::TextureDimension::D2,
        format: g::TextureFormat::Rgba8Unorm,
        usage: g::TextureUsages::COPY_SRC | g::TextureUsages::COPY_DST,
        view_formats: &[],
    });
    let bytes = crate::map_image::pixels("fn main() {\n  println!(\"test\");\n}", 64, 128);
    let layout = g::TexelCopyBufferLayout {
        offset: 0,
        bytes_per_row: Some(256),
        rows_per_image: Some(128),
    };
    queue.write_texture(texture.as_image_copy(), &bytes, layout, extent);
    let buffer = device.create_buffer(&g::BufferDescriptor {
        label: None,
        size: bytes.len() as u64,
        usage: g::BufferUsages::MAP_READ | g::BufferUsages::COPY_DST,
        mapped_at_creation: false,
    });
    let mut encoder = device.create_command_encoder(&Default::default());
    encoder.copy_texture_to_buffer(
        texture.as_image_copy(),
        g::TexelCopyBufferInfo {
            buffer: &buffer,
            layout,
        },
        extent,
    );
    queue.submit([encoder.finish()]);
    let (tx, rx) = std::sync::mpsc::channel();
    buffer
        .slice(..)
        .map_async(g::MapMode::Read, move |r| tx.send(r).unwrap());
    let _ = device.poll(g::Maintain::Wait);
    rx.recv().unwrap().unwrap();
    assert_eq!(&*buffer.slice(..).get_mapped_range(), bytes.as_slice());
    buffer.unmap();
}
