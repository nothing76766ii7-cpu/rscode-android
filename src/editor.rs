// Android extraction from RSCode editor.rs and edit.rs; desktop services omitted.
pub mod cursor; pub mod search; pub use cursor::Position;
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Indentation {
    pub tab_size: usize,
    /// `indentSize`; `None` while it follows the tab size (`'tabSize'`).
    pub indent_size: Option<usize>,
    pub insert_spaces: bool,
}

impl Indentation {
    pub fn indent_size(&self) -> usize {
        self.indent_size.unwrap_or(self.tab_size)
    }
}
pub fn guess_indentation(lines: &[String], default: Indentation) -> Indentation {
    const ALLOWED_TAB_SIZE_GUESSES: [usize; 7] = [2, 4, 6, 8, 3, 5, 7];
    const MAX_ALLOWED_TAB_SIZE_GUESS: usize = 8;
    let (mut lines_with_tabs, mut lines_with_spaces) = (0, 0);
    let mut previous_line: Vec<u16> = Vec::new();
    let mut previous_indentation = 0;
    let mut spaces_diff_count = [0usize; 9];
    for line in lines.iter().take(10000) {
        let line: Vec<u16> = line.encode_utf16().collect();
        let Some(indentation) = line.iter().position(|&c| c != u16::from(b' ') && c != u16::from(b'\t')) else { continue };
        let tabs = line[..indentation].iter().filter(|&&c| c == u16::from(b'\t')).count();
        if tabs > 0 {
            lines_with_tabs += 1;
        } else if indentation > 1 {
            lines_with_spaces += 1;
        }
        let diff = spaces_diff(&previous_line, previous_indentation, &line, indentation);
        if diff.looks_like_alignment && !(default.insert_spaces && default.tab_size == diff.spaces) {
            continue;
        }
        if diff.spaces <= MAX_ALLOWED_TAB_SIZE_GUESS {
            spaces_diff_count[diff.spaces] += 1;
        }
        previous_line = line;
        previous_indentation = indentation;
    }

    let mut insert_spaces = default.insert_spaces;
    if lines_with_tabs != lines_with_spaces {
        insert_spaces = lines_with_tabs < lines_with_spaces;
    }
    let mut tab_size = default.tab_size;
    if insert_spaces {
        let mut best_score = 0;
        for size in ALLOWED_TAB_SIZE_GUESSES {
            if spaces_diff_count[size] > best_score {
                best_score = spaces_diff_count[size];
                tab_size = size;
            }
        }
        // Indented 4 most often but 2 nearly as often: the file is probably indented by 2 with nested blocks.
        if tab_size == 4 && spaces_diff_count[4] > 0 && spaces_diff_count[2] > 0 && spaces_diff_count[2] * 3 >= spaces_diff_count[4] * 2 {
            tab_size = 2;
        }
    }
    Indentation { tab_size, indent_size: None, insert_spaces }
}

struct SpacesDiff {
    spaces: usize,
    looks_like_alignment: bool,
}

/// `spacesDiff`: how much the indentation of `b` differs from `a`, in spaces, where it is unambiguous.
fn spaces_diff(a: &[u16], a_length: usize, b: &[u16], b_length: usize) -> SpacesDiff {
    let none = SpacesDiff { spaces: 0, looks_like_alignment: false };
    let space = u16::from(b' ');
    let common = a[..a_length].iter().zip(&b[..b_length]).take_while(|(x, y)| x == y).count();
    let count = |s: &[u16]| (s.iter().filter(|&&c| c == space).count(), s.iter().filter(|&&c| c != space).count());
    let (a_spaces, a_tabs) = count(&a[common..a_length]);
    let (b_spaces, b_tabs) = count(&b[common..b_length]);
    if (a_spaces > 0 && a_tabs > 0) || (b_spaces > 0 && b_tabs > 0) {
        return none;
    }
    let tabs_diff = a_tabs.abs_diff(b_tabs);
    let spaces = a_spaces.abs_diff(b_spaces);
    if tabs_diff == 0 {
        // `b` lines up with a space in `a` after a line ending in a comma: alignment, not indentation.
        let looks_like_alignment = spaces > 0
            && b_spaces >= 1
            && b_spaces - 1 < a.len()
            && b_spaces < b.len()
            && b[b_spaces] != space
            && a[b_spaces - 1] == space
            && a.last() == Some(&u16::from(b','));
        return SpacesDiff { spaces, looks_like_alignment };
    }
    if spaces % tabs_diff == 0 {
        return SpacesDiff { spaces: spaces / tabs_diff, looks_like_alignment: false };
    }
    none
}
#[cfg(test)]
const WORD_SEPARATORS: &str = "`~!@#$%^&*()-=+[{]}\\|;:'\",.<>/?";
pub fn text_between(lines: &[String], start: Position, end: Position) -> String {
    if start.line == end.line {
        return lines[start.line].chars().skip(start.column).take(end.column - start.column).collect();
    }
    let mut text: String = lines[start.line].chars().skip(start.column).collect();
    for line in &lines[start.line + 1..end.line] {
        text.push('\n');
        text.push_str(line);
    }
    text.push('\n');
    text.extend(lines[end.line].chars().take(end.column));
    text
}

pub mod zoom;
pub mod section_headers;
