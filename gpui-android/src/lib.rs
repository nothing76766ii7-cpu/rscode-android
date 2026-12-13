//! Android raw handles for gpui_wgpu::WgpuRenderer::new and replace_surface.
#![cfg(target_os = "android")]

use jni::{JNIEnv, objects::JObject};
use raw_window_handle::{
    AndroidNdkWindowHandle, DisplayHandle, HandleError, HasDisplayHandle, HasWindowHandle,
    WindowHandle,
};
use std::{ffi::c_void, ptr::NonNull, sync::Arc};

#[link(name = "android")]
unsafe extern "C" {
    fn ANativeWindow_fromSurface(
        env: *mut jni::sys::JNIEnv,
        surface: jni::sys::jobject,
    ) -> *mut c_void;
    fn ANativeWindow_release(window: *mut c_void);
    fn ANativeWindow_acquire(window: *mut c_void);
    fn ANativeWindow_getWidth(window: *mut c_void) -> i32;
    fn ANativeWindow_getHeight(window: *mut c_void) -> i32;
}

#[derive(Debug)]
struct Reference(NonNull<c_void>);

// The NDK's ref-counted ANativeWindow is not a JNIEnv or a Java local
// reference. Cloning the owner and querying dimensions may cross threads;
// rendering and SurfaceHolder callbacks must still be serialized.
unsafe impl Send for Reference {}
unsafe impl Sync for Reference {}

impl Drop for Reference {
    fn drop(&mut self) {
        unsafe { ANativeWindow_release(self.0.as_ptr()) }
    }
}

#[derive(Debug, Clone)]
pub struct NativeWindow(Arc<Reference>);

impl NativeWindow {
    /// Call on the Java callback thread. A released Surface may return None.
    /// Propagate JNI errors to Java before making any further JNI calls.
    pub fn from_surface(
        env: &mut JNIEnv<'_>,
        surface: &JObject<'_>,
    ) -> jni::errors::Result<Option<Self>> {
        if surface.is_null() || !env.is_instance_of(surface, "android/view/Surface")? {
            return Ok(None);
        }
        // fromSurface transfers one owned reference, unlike getWindow.
        let ptr = unsafe { ANativeWindow_fromSurface(env.get_raw(), surface.as_raw()) };
        let owner = NonNull::new(ptr).map(|p| Self(Arc::new(Reference(p))));
        if env.exception_check()? {
            return Err(jni::errors::Error::JavaException);
        }
        Ok(owner)
    }

    /// Retain a window borrowed from an NDK callback.
    ///
    /// # Safety
    /// `window` must be a live ANativeWindow for the duration of this call.
    pub unsafe fn retain(window: NonNull<c_void>) -> Self {
        unsafe { ANativeWindow_acquire(window.as_ptr()) };
        Self(Arc::new(Reference(window)))
    }

    /// Initial buffer dimensions. Use surfaceChanged for subsequent sizes.
    pub fn extent(&self) -> Option<Extent> {
        let p = self.0.0.as_ptr();
        unsafe { Extent::new(ANativeWindow_getWidth(p), ANativeWindow_getHeight(p)) }
    }
}

impl HasWindowHandle for NativeWindow {
    fn window_handle(&self) -> Result<WindowHandle<'_>, HandleError> {
        let handle = AndroidNdkWindowHandle::new(self.0.0);
        // The Arc keeps the NDK reference alive throughout this borrow.
        Ok(unsafe { WindowHandle::borrow_raw(handle.into()) })
    }
}

impl HasDisplayHandle for NativeWindow {
    fn display_handle(&self) -> Result<DisplayHandle<'_>, HandleError> {
        Ok(DisplayHandle::android())
    }
}

#[derive(Debug, Copy, Clone, Eq, PartialEq)]
pub struct Extent(i32, i32);

impl Extent {
    pub fn new(width: i32, height: i32) -> Option<Self> {
        (width > 0 && height > 0).then_some(Self(width, height))
    }

    pub fn pixels(self) -> (i32, i32) {
        (self.0, self.1)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use raw_window_handle::{RawDisplayHandle, RawWindowHandle};

    #[link(name = "mediandk")]
    unsafe extern "C" {
        fn AImageReader_new(
            width: i32,
            height: i32,
            format: i32,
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

    #[test]
    fn rejects_minimized_and_ndk_errors() {
        for dims in [(0, 1), (1, 0), (-22, 1), (1, -22)] {
            assert_eq!(Extent::new(dims.0, dims.1), None);
        }
    }

    #[test]
    fn image_reader_window_survives_owner_clone_and_thread_handoff() {
        fn renderer_contract<
            T: HasDisplayHandle + HasWindowHandle + Clone + Send + Sync + std::fmt::Debug + 'static,
        >() {
        }
        renderer_contract::<NativeWindow>();
        let mut reader = std::ptr::null_mut();
        let mut window = std::ptr::null_mut();
        const YUV_420_888: i32 = 35;
        assert_eq!(
            unsafe { AImageReader_new(128, 64, YUV_420_888, 2, &mut reader) },
            0
        );
        let reader = Reader(reader);
        assert_eq!(unsafe { AImageReader_getWindow(reader.0, &mut window) }, 0);
        let original = unsafe { NativeWindow::retain(NonNull::new(window).unwrap()) };
        let clone = original.clone();
        drop(original);
        let id = std::thread::spawn(move || {
            assert_eq!(clone.extent().unwrap().pixels(), (128, 64));
            assert!(matches!(
                clone.display_handle().unwrap().as_raw(),
                RawDisplayHandle::Android(_)
            ));
            match clone.window_handle().unwrap().as_raw() {
                RawWindowHandle::AndroidNdk(h) => h.a_native_window.as_ptr() as usize,
                _ => panic!("incorrect window variant"),
            }
        })
        .join()
        .unwrap();
        assert_eq!(id, window as usize);
    }
}
