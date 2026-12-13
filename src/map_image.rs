use crate::minimap::{CharRenderer, LineStyle, MinimapImage, render_line};

// Sample line starts, not full String copies. Memory is bounded by display resolution.
pub fn pixels(source: &str, w: usize, h: usize) -> Vec<u8> {
    let mut image = MinimapImage::new(w, h, [16, 21, 29, 255]);
    let count = source.as_bytes().iter().filter(|&&b| b == b'\n').count() + 1;
    let dy = (h / count).clamp(1, 5);
    let renderer = CharRenderer::create(1);
    let style = LineStyle {
        renderer: &renderer,
        render_characters: true,
        background: [16, 21, 29],
        background_alpha: 255,
        foreground_alpha: 255,
        use_lighter_font: false,
        font_scale: 1,
        char_width: 1,
        minimap_line_height: dy as f64,
        tab_size: 4,
    };
    let rows = count.min(h);
    let mut y = 0;
    for (index, line) in source.split('\n').enumerate() {
        if y >= rows {
            break;
        }
        if index != y * count / rows {
            continue;
        }
        let color = if line.trim_start().starts_with("//") {
            [123, 167, 125]
        } else if line.contains('{') {
            [100, 208, 221]
        } else {
            [186, 197, 220]
        };
        render_line(&mut image, &style, y * dy, line, &[(line.len(), color)]);
        y += 1;
    }
    image.data
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn bounds() {
        for (w, h) in [(1, 1), (90, 2), (64, 800)] {
            let pixels = pixels(&"😀\u{80}漢字\n\tfn x(){}\n".repeat(1000), w, h);
            assert_eq!(pixels.len(), 4 * w * h);
            assert!(pixels.chunks_exact(4).all(|c| c[3] == 255));
        }
    }
    #[test]
    fn draws() {
        assert_ne!(pixels("fn main() {}", 70, 4), pixels("", 70, 4));
    }
}
