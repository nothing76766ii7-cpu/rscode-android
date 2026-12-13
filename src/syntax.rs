use textmate::Registry;
thread_local! {static REGISTRY:Registry={
    let mut r=Registry::default();
    for (id,data) in [("general",include_str!("../grammars/general.json")),("hash",include_str!("../grammars/hash.json")),("json",include_str!("../grammars/json.json"))]{
        r.register_embedded(id,&format!("source.{id}"),data).expect("built-in grammar");
    }r
};}
// UTF-16 [start,end,color-index] triples. Scope stacks persist across lines in the window.
pub fn spans(text: &str, name: &str) -> Vec<i32> {
    let id = match name
        .rsplit('.')
        .next()
        .unwrap_or("")
        .to_ascii_lowercase()
        .as_str()
    {
        "py" | "sh" | "yml" | "yaml" | "rb" | "toml" | "bash" | "rspec" => "hash",
        "json" => "json",
        _ => "general",
    };
    REGISTRY.with(|r| {
        let Some(grammar) = r.grammar(id) else {
            return Vec::new();
        };
        let mut out = Vec::new();
        let mut state = None;
        let mut base = 0;
        for line in text.split('\n') {
            if line.len() > 8192 {
                state = None;
                base += line.encode_utf16().count() as i32 + 1;
                continue;
            }
            let Ok((tokens, next)) = grammar.tokenize_line(line, state.as_ref()) else {
                return out;
            };
            state = Some(next);
            let (mut prev, mut column) = (0, 0);
            for tok in tokens {
                let kind = match tok.scopes.scope_name.split('.').next().unwrap_or("") {
                    "comment" => 1,
                    "string" => 2,
                    "keyword" => 3,
                    "constant" => 4,
                    "entity" => 5,
                    _ => continue,
                };
                if tok.start >= tok.end {
                    continue;
                }
                column += line[prev..tok.start].encode_utf16().count() as i32;
                let end = column + line[tok.start..tok.end].encode_utf16().count() as i32;
                out.extend([base + column, base + end, kind]);
                prev = tok.end;
                column = end;
                if out.len() >= 4500 {
                    return out;
                }
            }
            base += line.encode_utf16().count() as i32 + 1;
        }
        out
    })
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn emoji() {
        assert_eq!(spans("😀 fn", "test.rs"), [3, 5, 3]);
    }
    #[test]
    fn comment() {
        assert!(
            spans("/* test\nreturn */\nreturn", "a.c")
                .chunks_exact(3)
                .any(|p| p == [18, 24, 3])
        );
    }
    #[test]
    fn hash() {
        assert_eq!(spans("# abc", "a.py"), [0, 5, 1]);
    }
}
