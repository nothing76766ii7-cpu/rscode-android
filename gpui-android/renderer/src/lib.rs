//! Render-thread surface slot for a GPUI PlatformWindow.
use anyhow::{Context, Result, ensure};
use gpui::{DevicePixels, Scene, Size};
use gpui_wgpu::{GpuContext, WgpuAtlas, WgpuRenderer, WgpuSurfaceConfig};
use rscode_android_window::{Extent, NativeWindow};
use std::sync::Arc;

fn size(extent: Extent) -> Size<DevicePixels> {
    let (width, height) = extent.pixels();
    Size {
        width: DevicePixels(width),
        height: DevicePixels(height),
    }
}

fn config(extent: Extent) -> WgpuSurfaceConfig {
    WgpuSurfaceConfig {
        size: size(extent),
        transparent: false,
        // Keep the negotiated mode on replacement, including FIFO fallback.
        preferred_present_mode: None,
    }
}

pub struct AndroidSurface {
    // Field order matters: GPUI holds a raw window handle until unconfigured.
    renderer: WgpuRenderer,
    context: GpuContext,
    window: Option<NativeWindow>,
}

impl AndroidSurface {
    pub fn new(context: GpuContext, window: NativeWindow, extent: Extent) -> Result<Self> {
        let renderer = WgpuRenderer::new(context.clone(), &window, config(extent), None)?;
        Ok(Self {
            renderer,
            context,
            window: Some(window),
        })
    }

    /// Call synchronously before SurfaceHolder.surfaceDestroyed returns.
    pub fn detach(&mut self) {
        self.renderer.unconfigure_surface();
        self.window = None;
    }

    /// For a replacement on the same GPU. Keep the atlas across rotation.
    /// On failure no further draws are submitted until successful reattachment.
    pub fn attach(&mut self, window: NativeWindow, extent: Extent) -> Result<()> {
        self.detach();
        let (w, h) = extent.pixels();
        let max = self.renderer.max_texture_size();
        ensure!(
            w as u32 <= max && h as u32 <= max,
            "surface exceeds device limits"
        );
        ensure!(
            !self.renderer.device_lost(),
            "lost GPU requires window rebuild"
        );
        let slot = self.context.try_borrow()?;
        let context = slot.as_ref().context("missing GPUI device")?;
        self.renderer
            .replace_surface(&window, config(extent), &context.instance)?;
        self.window = Some(window);
        Ok(())
    }

    pub fn resize(&mut self, extent: Extent) {
        if self.window.is_some() {
            self.renderer.update_drawable_size(size(extent));
        }
    }

    pub fn draw(&mut self, scene: &Scene) -> Result<bool> {
        if self.window.is_none() {
            return Ok(false);
        }
        ensure!(
            !self.renderer.device_lost(),
            "lost GPU requires window rebuild"
        );
        Ok(self.renderer.draw(scene))
    }

    pub fn atlas(&self) -> Arc<WgpuAtlas> {
        self.renderer.sprite_atlas().clone()
    }
}
