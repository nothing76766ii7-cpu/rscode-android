//! One blocking JNI call per terminal. Only the worker owns the master and child;
//! cancellation does not race a close against a recycled fd on the UI thread.
use jni::{
    JNIEnv,
    objects::{JByteArray, JClass, JObject, JValue},
    sys::jint,
};
use std::{
    ffi::OsStr,
    fs::{File, OpenOptions},
    io::{self, Read, Write},
    os::{
        fd::{AsRawFd, FromRawFd},
        unix::{ffi::OsStrExt, fs::OpenOptionsExt, process::CommandExt},
    },
    path::Path,
    process::{Child, Command},
};

const BLOCK: usize = 8192;
struct Shell {
    master: File,
    child: Child,
    exited: bool,
}

impl Shell {
    fn launch(home: &Path) -> io::Result<Self> {
        // Atomic CLOEXEC matters when two tabs start concurrently.
        let fd = unsafe {
            libc::posix_openpt(libc::O_RDWR | libc::O_NOCTTY | libc::O_CLOEXEC | libc::O_NONBLOCK)
        };
        if fd < 0 {
            return Err(io::Error::last_os_error());
        }
        let master = unsafe { File::from_raw_fd(fd) };
        if unsafe { libc::grantpt(fd) < 0 || libc::unlockpt(fd) < 0 } {
            return Err(io::Error::last_os_error());
        }
        let mut name = [0; 128];
        let err = unsafe { libc::ptsname_r(fd, name.as_mut_ptr(), name.len()) };
        if err != 0 {
            return Err(if err < 0 {
                io::Error::last_os_error()
            } else {
                io::Error::from_raw_os_error(err)
            });
        }
        let slave = OpenOptions::new()
            .read(true)
            .write(true)
            .custom_flags(libc::O_NOCTTY)
            .open(OsStr::from_bytes(
                unsafe { std::ffi::CStr::from_ptr(name.as_ptr()) }.to_bytes(),
            ))?;
        let size = libc::winsize {
            ws_row: 24,
            ws_col: 80,
            ws_xpixel: 0,
            ws_ypixel: 0,
        };
        if unsafe { libc::ioctl(fd, libc::TIOCSWINSZ, &size) } < 0 {
            return Err(io::Error::last_os_error());
        }
        let mut cmd = Command::new("/system/bin/sh");
        cmd.arg("-i")
            .current_dir(home)
            .env_clear()
            .env("HOME", home)
            .env("TMPDIR", home)
            .env("PATH", "/system/bin")
            .env("TERM", "dumb")
            .env("PS1", "$ ")
            .stdin(slave.try_clone()?)
            .stdout(slave.try_clone()?)
            .stderr(slave);
        // No allocation or JVM calls in the forked child before exec.
        unsafe {
            cmd.pre_exec(|| {
                if libc::setsid() < 0 || libc::ioctl(0, libc::TIOCSCTTY, 0) < 0 {
                    return Err(io::Error::last_os_error());
                }
                let mut mask = std::mem::zeroed();
                libc::sigemptyset(&mut mask);
                if libc::sigprocmask(libc::SIG_SETMASK, &mask, std::ptr::null_mut()) < 0 {
                    return Err(io::Error::last_os_error());
                }
                for signal in [
                    libc::SIGINT,
                    libc::SIGQUIT,
                    libc::SIGTSTP,
                    libc::SIGTTIN,
                    libc::SIGTTOU,
                    libc::SIGHUP,
                    libc::SIGCHLD,
                    libc::SIGPIPE,
                ] {
                    libc::signal(signal, libc::SIG_DFL);
                }
                Ok(())
            });
        }
        Ok(Self {
            master,
            child: cmd.spawn()?,
            exited: false,
        })
    }

    fn drive(
        &mut self,
        mut exchange: impl FnMut(&mut [u8], usize, bool) -> io::Result<i32>,
    ) -> io::Result<i32> {
        let mut buffer = [0u8; BLOCK];
        let mut pending = Vec::new();
        let mut sent = 0;
        let mut hangups = 0;
        loop {
            let mut poll = libc::pollfd {
                fd: self.master.as_raw_fd(),
                events: libc::POLLIN | if pending.is_empty() { 0 } else { libc::POLLOUT },
                revents: 0,
            };
            if unsafe { libc::poll(&mut poll, 1, 60) } < 0 {
                let e = io::Error::last_os_error();
                if e.kind() == io::ErrorKind::Interrupted {
                    continue;
                }
                return Err(e);
            }
            let mut eof = false;
            let count = if poll.revents & (libc::POLLIN | libc::POLLHUP | libc::POLLERR) != 0 {
                match self.master.read(&mut buffer) {
                    Ok(0) => {
                        eof = true;
                        0
                    }
                    Ok(n) => n,
                    Err(e) if e.raw_os_error() == Some(libc::EIO) => {
                        eof = true;
                        0
                    }
                    Err(e)
                        if matches!(
                            e.kind(),
                            io::ErrorKind::WouldBlock | io::ErrorKind::Interrupted
                        ) =>
                    {
                        0
                    }
                    Err(e) => return Err(e),
                }
            } else {
                0
            };
            let n = exchange(&mut buffer, count, pending.is_empty() && !eof)?;
            if n < 0 {
                return Ok(-1);
            }
            if n > 0 {
                if n as usize > BLOCK || !pending.is_empty() {
                    return Err(io::Error::other("invalid terminal input"));
                }
                pending.extend_from_slice(&buffer[..n as usize]);
            }
            if count == 0 {
                if let Some(status) = self.child.try_wait()? {
                    self.exited = true;
                    return Ok(status.code().unwrap_or(-1));
                }
                if eof {
                    // Linux can close the slave just before publishing the exit status.
                    if hangups == 10 {
                        return Ok(-1);
                    }
                    hangups += 1;
                    std::thread::sleep(std::time::Duration::from_millis(5));
                    continue;
                }
            }
            if !pending.is_empty() {
                match self.master.write(&pending[sent..]) {
                    Ok(0) => return Err(io::ErrorKind::WriteZero.into()),
                    Ok(n) => {
                        sent += n;
                        if sent == pending.len() {
                            pending.clear();
                            sent = 0;
                        }
                    }
                    Err(e)
                        if matches!(
                            e.kind(),
                            io::ErrorKind::WouldBlock | io::ErrorKind::Interrupted
                        ) =>
                    {
                        ()
                    }
                    Err(e) => return Err(e),
                }
            }
        }
    }
}

impl Drop for Shell {
    fn drop(&mut self) {
        if self.exited {
            return;
        }
        // Signal only groups belonging to this PTY session, before reaping its leader.
        let leader = self.child.id() as libc::pid_t;
        unsafe {
            let fg = libc::tcgetpgrp(self.master.as_raw_fd());
            if fg > 1 && libc::getsid(fg) == leader {
                libc::kill(-fg, libc::SIGKILL);
            }
            if leader > 1 && libc::getsid(leader) == leader {
                libc::kill(-leader, libc::SIGKILL);
            }
        }
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_rscode_mobile_Terminal_runShell(
    mut env: JNIEnv,
    _: JClass,
    pump: JObject,
    home: JByteArray,
) -> jint {
    let result = (|| -> io::Result<i32> {
        let path = env.convert_byte_array(home).map_err(io::Error::other)?;
        let mut shell = Shell::launch(Path::new(OsStr::from_bytes(&path)))?;
        let shared = env.new_byte_array(BLOCK as i32).map_err(io::Error::other)?;
        shell.drive(|bytes, count, ready| {
            // JNI jbyte and u8 have identical representation; a single array is reused.
            let signed = unsafe {
                std::slice::from_raw_parts_mut(bytes.as_mut_ptr().cast::<i8>(), bytes.len())
            };
            if count != 0 {
                env.set_byte_array_region(&shared, 0, &signed[..count])
                    .map_err(io::Error::other)?;
            }
            let n = env
                .call_method(
                    &pump,
                    "exchange",
                    "([BIZ)I",
                    &[
                        JValue::Object(&shared),
                        JValue::Int(count as i32),
                        JValue::Bool(ready.into()),
                    ],
                )
                .and_then(|v| v.i())
                .map_err(io::Error::other)?;
            if n > 0 && n as usize <= BLOCK {
                env.get_byte_array_region(&shared, 0, &mut signed[..n as usize])
                    .map_err(io::Error::other)?;
            }
            Ok(n)
        })
    })();
    result.unwrap_or_else(|e| {
        if !env.exception_check().unwrap_or(true) {
            let _ = env.throw_new("java/io/IOException", e.to_string());
        }
        -1
    })
}

#[cfg(all(test, target_os = "android"))]
mod tests {
    use super::*;
    #[test]
    fn interactive_pty() {
        let mut sh = Shell::launch(&std::env::current_dir().unwrap()).unwrap();
        let mut output = Vec::new();
        let start = std::time::Instant::now();
        let mut command = Some(b"test -t 0 && test -t 1 && echo tty-$$; exit 7\r".as_slice());
        let code = sh
            .drive(|bytes, n, ready| {
                output.extend_from_slice(&bytes[..n]);
                assert!(start.elapsed().as_secs() < 5);
                if ready && let Some(c) = command.take() {
                    bytes[..c.len()].copy_from_slice(c);
                    return Ok(c.len() as i32);
                }
                Ok(0)
            })
            .unwrap();
        assert!(String::from_utf8_lossy(&output).contains(&format!("tty-{}", sh.child.id())));
        assert_eq!(code, 7);
    }

    #[test]
    fn cancel_reaps_only_its_shell() {
        let home = std::env::current_dir().unwrap();
        let mut a = Shell::launch(&home).unwrap();
        let mut b = Shell::launch(&home).unwrap();
        let pid = a.child.id() as libc::pid_t;
        assert_eq!(a.drive(|_, _, _| Ok(-1)).unwrap(), -1);
        drop(a);
        assert_eq!(
            unsafe { libc::waitpid(pid, std::ptr::null_mut(), libc::WNOHANG) },
            -1
        );
        assert_eq!(
            io::Error::last_os_error().raw_os_error(),
            Some(libc::ECHILD)
        );
        assert!(b.child.try_wait().unwrap().is_none());
    }

    #[test]
    fn ctrl_c_interrupts_foreground_command() {
        let mut sh = Shell::launch(&std::env::current_dir().unwrap()).unwrap();
        let start = std::time::Instant::now();
        let mut phase = 0;
        let code = sh
            .drive(|bytes, _, ready| {
                if start.elapsed().as_secs() > 4 {
                    return Ok(-1);
                }
                if !ready {
                    return Ok(0);
                }
                let cmd: &[u8] = match phase {
                    0 => b"sleep 10\r",
                    1 if start.elapsed().as_millis() > 300 => b"\x03",
                    2 if start.elapsed().as_millis() > 600 => b"exit 9\r",
                    _ => return Ok(0),
                };
                bytes[..cmd.len()].copy_from_slice(cmd);
                phase += 1;
                Ok(cmd.len() as i32)
            })
            .unwrap();
        assert_eq!(code, 9);
    }
}
