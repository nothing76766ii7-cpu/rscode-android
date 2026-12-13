// Android extraction from RSCode cursor.rs; desktop cursor commands omitted.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, PartialOrd, Ord)]
pub struct Position {
    pub line: usize,
    pub column: usize,
}

impl Position {
    pub fn new(line: usize, column: usize) -> Self {
        Position { line, column }
    }
}
pub fn line_len(lines: &[String], line: usize) -> usize {
    lines[line].chars().count()
}
pub fn last_position(lines: &[String]) -> Position {
    let line = lines.len() - 1;
    Position::new(line, line_len(lines, line))
}
