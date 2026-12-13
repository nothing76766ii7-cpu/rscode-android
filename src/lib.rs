pub mod editor;
mod gpu;
mod map_image;
pub mod minimap;
#[cfg(target_os = "android")]
mod pty;
mod syntax;
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn utf16_offsets() {
        assert_eq!(matches_for("😀a\nA", "a", false), [2, 3, 4, 5]);
    }
    #[test]
    fn multiline() {
        assert_eq!(matches_for("😀a\nA", "a\nA", true), [2, 5]);
    }
    #[test]
    fn empty() {
        assert!(matches_for("", "", false).is_empty());
    }
    #[test]
    fn spaces() {
        assert_eq!(indent("if x {\n  x\n  y\n}"), 2);
    }
    #[test]
    fn tabs() {
        assert_eq!(indent("x\n\ty\n\tz"), -1);
    }
}
use editor::{
    Indentation, Position, guess_indentation,
    search::{SearchParams, find_matches},
};
use jni::{
    JNIEnv,
    objects::{JByteArray, JClass},
    sys::jintArray,
};
fn lines(s: &str) -> Vec<String> {
    s.split('\n').map(str::to_owned).collect()
}
fn indent(s: &str) -> i32 {
    let mode = guess_indentation(
        &lines(s),
        Indentation {
            tab_size: 4,
            indent_size: None,
            insert_spaces: true,
        },
    );
    if mode.insert_spaces {
        mode.tab_size as i32
    } else {
        -1
    }
}
fn matches_for(s: &str, q: &str, case: bool) -> Vec<i32> {
    let text = lines(s);
    let params = SearchParams {
        search_string: q,
        is_regex: false,
        match_case: case,
        word_separators: None,
    };
    let hits = find_matches(
        &text,
        &params,
        Position::default()..editor::cursor::last_position(&text),
        false,
        999,
    );
    // Android selections use UTF-16 offsets. The upstream model counts Unicode scalars.
    // Find results are sorted and non-overlapping. Visit each character at most once.
    let (mut line, mut column, mut offset) = (0, 0, 0);
    let mut out = Vec::with_capacity(hits.len() * 2);
    let mut chars = s.chars();
    for hit in hits {
        for pos in [hit.range.start, hit.range.end] {
            while (line, column) < (pos.line, pos.column) {
                let Some(ch) = chars.next() else {
                    return Vec::new();
                };
                offset += ch.len_utf16() as i32;
                if ch == '\n' {
                    line += 1;
                    column = 0
                } else {
                    column += 1
                }
            }
            out.push(offset);
        }
    }
    out
}
fn changes(old: &str, new: &str) -> Vec<i32> {
    let result = diff::compute_diff(
        &lines(old),
        &lines(new),
        diff::DiffOptions {
            ignore_trim_whitespace: false,
            max_computation_time_ms: 300,
            compute_moves: false,
            extend_to_subwords: false,
        },
    );
    let mut out = vec![i32::from(result.hit_timeout)];
    for m in result.changes {
        out.extend([
            m.original.start as i32,
            m.original.end as i32,
            m.modified.start as i32,
            m.modified.end as i32,
        ]);
    }
    out
}
#[test]
fn changed_line() {
    assert_eq!(changes("abc\nxyz", "abc\n123"), [0, 2, 3, 2, 3]);
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_rscode_mobile_Main_analyze(
    env: JNIEnv,
    _: JClass,
    mode: i32,
    a: JByteArray,
    b: JByteArray,
) -> jintArray {
    let run = || -> Option<jintArray> {
        let read = |v: JByteArray| String::from_utf8(env.convert_byte_array(v).ok()?).ok();
        let a = read(a)?;
        let b = read(b)?;
        let data = match mode {
            0 => vec![indent(&a)],
            1 | 2 => matches_for(&a, &b, mode == 2),
            3 => changes(&a, &b),
            4 => headers(&a),
            5 => syntax::spans(&a, &b),
            _ => return None,
        };
        let out = env.new_int_array(data.len() as i32).ok()?;
        env.set_int_array_region(&out, 0, &data).ok()?;
        Some(out.into_raw())
    };
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(run))
        .ok()
        .flatten()
        .unwrap_or(std::ptr::null_mut())
}
fn headers(source: &str) -> Vec<i32> {
    use editor::section_headers::*;
    let text = lines(source);
    let region = onig::Regex::new(r"^\s*(?://\s*)?#region\s+").ok();
    let rows = find_section_headers(
        &text,
        &FindOptions {
            region_start: region.as_ref(),
            mark_regex: Some(MARK_SECTION_HEADER_REGEX),
            block_comment: Some(("/*", "*/")),
        },
    );
    let mut starts = Vec::with_capacity(text.len());
    let mut pos = 0;
    for l in &text {
        starts.push(pos);
        pos += l.encode_utf16().count() as i32 + 1;
    }
    rows.into_iter()
        .take(500)
        .map(|r| starts[r.start.line])
        .collect()
}
#[test]
fn sections_have_android_offsets() {
    assert_eq!(headers("😀\n// MARK: part 1"), [3]);
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_rscode_mobile_Workbench_zoom(
    _: JNIEnv,
    _: JClass,
    level: i32,
) -> f32 {
    let mut z = editor::zoom::EditorZoom::default();
    z.set_level(level as f32);
    z.multiplier()
}
#[test]
fn long_document_unicode_offsets() {
    let prefix = "😀".repeat(100_000);
    let text = prefix + &"βx".repeat(1100);
    let result = matches_for(&text, "β", true);
    assert_eq!(result.len(), 1998);
    assert_eq!(&result[1996..], &[201996, 201997]);
}

#[cfg(test)]
#[test]
#[ignore = "manual benchmark"]
fn mobile_microbench() {
    use std::{hint::black_box, time::Instant};
    fn sample<T>(label: &str, mut f: impl FnMut() -> T) {
        black_box(f());
        let mut times = [0u128; 11];
        for slot in &mut times {
            let start = Instant::now();
            black_box(f());
            *slot = start.elapsed().as_micros();
        }
        times.sort();
        println!(
            "BENCH {label}: median {} us, max {} us",
            times[5], times[10]
        );
    }
    let file = "fn main() { let x = 42; } // demo\n".repeat(23000);
    let prefix = "😀".repeat(100000) + &"βx".repeat(1100);
    sample("search 999 hits after 100k emoji", || {
        matches_for(&prefix, "β", true)
    });
    sample("minimap 96x1300 of 23k lines", || {
        map_image::pixels(&file, 96, 1300)
    });
    sample("TextMate window 16000 bytes", || {
        syntax::spans(&file[..16000], "sample.rs")
    });
}
