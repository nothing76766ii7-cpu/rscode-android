//! Real Android BufferQueues; requires a GPU and NDK API 26+.
use gpui::Scene;
use rscode_android_window::NativeWindow;
use rscode_gpui_surface::AndroidSurface;
use std::{ffi::c_void, ptr::NonNull, sync::Arc};

#[link(name = "mediandk")]
unsafe extern "C" {
    fn AImageReader_newWithUsage(
        width: i32,
        height: i32,
        format: i32,
        usage: u64,
        count: i32,
        out: *mut *mut c_void,
    ) -> i32;
    fn AImageReader_getWindow(reader: *mut c_void, out: *mut *mut c_void) -> i32;
    fn AImageReader_delete(reader: *mut c_void);
}

struct Reader(*mut c_void);
impl Drop for Reader {
    fn drop(&mut self) {
        unsafe { AImageReader_delete(self.0) }
    }
}

impl Reader {
    fn new(w: i32, h: i32) -> Self {
        const RGBA_8888: i32 = 1;
        const CPU_READ_OFTEN: u64 = 3;
        let mut ptr = std::ptr::null_mut();
        let result =
            unsafe { AImageReader_newWithUsage(w, h, RGBA_8888, CPU_READ_OFTEN, 3, &mut ptr) };
        assert_eq!(result, 0);
        Self(ptr)
    }
    fn window(&self) -> NativeWindow {
        let mut ptr = std::ptr::null_mut();
        assert_eq!(unsafe { AImageReader_getWindow(self.0, &mut ptr) }, 0);
        unsafe { NativeWindow::retain(NonNull::new(ptr).unwrap()) }
    }
}

#[test]
fn gpui_presents_after_rotation_without_replacing_atlas() -> anyhow::Result<()> {
    let portrait = Reader::new(128, 256);
    let landscape = Reader::new(256, 128);
    let first = portrait.window();
    let second = landscape.window();
    let size = first.extent().unwrap();
    let mut surface = AndroidSurface::new(Default::default(), first, size)?;
    let atlas = surface.atlas();
    let scene = Scene::default();
    assert!(surface.draw(&scene)?);
    surface.detach();
    surface.detach();
    assert!(!surface.draw(&scene)?);
    let replacement_size = second.extent().unwrap();
    surface.attach(second, replacement_size)?;
    assert!(Arc::ptr_eq(&atlas, &surface.atlas()));
    assert!(surface.draw(&scene)?);
    Ok(())
}
