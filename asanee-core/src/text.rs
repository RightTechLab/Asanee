//! Words that came from somebody else, made fit for the screen.

const MAX_CHARS: usize = 200;

/// One short line. A line break, an invisible character or a change of direction could make a stranger's words look
/// like the app's own.
pub fn plain(text: &str) -> String {
    let hidden = |c: &char| matches!(c, '\u{ad}' | '\u{61c}' | '\u{200b}' | '\u{200e}' | '\u{200f}' | '\u{202a}'..='\u{202e}' | '\u{2060}'..='\u{206f}' | '\u{feff}');
    let spaced: String = text.chars().filter(|c| !hidden(c)).map(|c| if c.is_control() { ' ' } else { c }).collect();
    let line = spaced.split_whitespace().collect::<Vec<_>>().join(" ");
    match line.char_indices().nth(MAX_CHARS) {
        Some((end, _)) => format!("{}…", &line[..end]),
        None => line,
    }
}

#[cfg(test)]
mod tests {
    use super::plain;

    #[test]
    fn is_one_short_visible_line() {
        assert_eq!(plain(" ร้าน\n\n\u{202e}กาแฟ\u{200b}  A\tB "), "ร้าน กาแฟ A B");
        assert_eq!(plain(&"ก".repeat(5_000)).chars().count(), 201);
        assert_eq!(plain("\u{200b}\n"), "");
    }
}
