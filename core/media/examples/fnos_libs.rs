//! 本地调试用：逐个飞牛媒体库打印前几条，核对多库时数据有没有串。
//!
//!   HOMEDIR=$HOME cargo run -p dvplayer-media --example fnos_libs
//!
//! 从 macOS 的设置文件里取第一个 fnos 源（含明文密码，只在开发机用）。

use dvplayer_media::models::ListQuery;
use dvplayer_media::sources::FnOsSource;

fn main() {
    let home = std::env::var("HOMEDIR").unwrap_or_else(|_| ".".into());
    let dir = format!("{home}/Library/Application Support/DvPlayer");
    let mut sources = Vec::new();
    for entry in std::fs::read_dir(&dir).expect("settings dir") {
        let path = entry.expect("dir entry").path();
        if path.extension().and_then(|e| e.to_str()) != Some("json") {
            continue;
        }
        let Ok(raw) = std::fs::read_to_string(&path) else {
            continue;
        };
        let Ok(doc) = serde_json::from_str::<serde_json::Value>(&raw) else {
            continue;
        };
        let Some(list) = doc["sources"].as_array() else {
            continue;
        };
        if list.iter().any(|s| s["kind"] == "fnos") {
            println!("settings file: {}", path.display());
            sources = list.clone();
            break;
        }
    }
    assert!(!sources.is_empty(), "no settings file with fnos source");

    for entry in sources.iter().filter(|s| s["kind"] == "fnos") {
        let base = entry["base"].as_str().unwrap_or_default().to_string();
        let user = entry["username"].as_str().unwrap_or_default().to_string();
        let pass = entry["password"].as_str().unwrap_or_default().to_string();
        let name = entry["name"].as_str().unwrap_or_default().to_string();
        println!("== source {name} {base}");

        let mut source = FnOsSource::new(
            "probe".into(),
            name,
            base,
            user,
            pass,
            entry["proxy"].as_str().unwrap_or_default().to_string(),
        );
        if let Err(err) = source.login() {
            println!("login ERR: {err}");
            continue;
        }

        let libraries = match source.libraries() {
            Ok(v) => v,
            Err(err) => {
                println!("libraries ERR: {err}");
                continue;
            }
        };
        println!("libraries n={}", libraries.len());
        for library in &libraries {
            match source.items(&library.id, 1, 5, &ListQuery::default()) {
                Ok(paged) => {
                    println!("  lib {} | {} | total={}", library.id, library.title, paged.total);
                    for item in &paged.items {
                        println!("    {} | {}", item.id, item.title);
                    }
                }
                Err(err) => println!("  lib {} | {} ERR: {err}", library.id, library.title),
            }
        }
    }
}
