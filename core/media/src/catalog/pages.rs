use super::*;
use sha2::{Digest, Sha256};
use std::{collections::VecDeque, sync::{LazyLock, Mutex}, time::Instant};

#[derive(PartialEq)]
struct Key {
    source: String,
    login: [u8; 32],
    raw: String,
    sort: String,
    descending: bool,
    limit: u32,
    cursor: u64,
}

struct PageEntry { key: Key, at: Instant, bytes: std::sync::Arc<[u8]> }
static PAGES: LazyLock<Mutex<VecDeque<PageEntry>>> = LazyLock::new(Default::default);

pub(super) fn browse(config: &SourceConfig, node: &Node, q: &Value, dir: &str) -> Res<Value> {
    let key = Key {
        source: config.id.clone(), login: Sha256::digest(config.credential.as_bytes()).into(),
        raw: node.raw.clone(), sort: q["sort"].as_str().unwrap_or("name").into(),
        descending: q["descending"].as_bool().unwrap_or(false),
        cursor: q["cursor"].as_u64().unwrap_or(0),
        limit: q["limit"].as_u64().unwrap_or(100).clamp(1,100) as u32,
    };
    let hit = {
        let mut cache = PAGES.lock().map_err(|_| "目录缓存不可用")?;
        cache.retain(|e| e.at.elapsed() < Duration::from_secs(300) &&
            !(e.key.source == key.source && (e.key.login != key.login || (q["refresh"] == true && e.key.raw == key.raw))));
        cache.iter().find(|e| e.key == key).map(|e| e.bytes.clone())
    };
    if let Some(bytes) = hit { return serde_json::from_slice(&bytes).map_err(|e| e.to_string()); }
    let page = catalog_page(config,&key.raw,key.cursor,key.limit,&key.sort,key.descending)?;
    if page.nodes.iter().any(|n| n.kind == "folder") && Path::new(dir).join("cloud-library.sqlite3").is_file() {
        let db = open(dir)?;
        if authorize(&db, std::slice::from_ref(config), &key.source, false).is_ok() {
            let mut update = db.prepare("UPDATE shortcut SET name=CASE WHEN name=json_extract(node,'$.name') THEN ?1 ELSE name END,node=?2 WHERE source=?3 AND raw=?4 AND node<>?2").map_err(sql_error)?;
            for child in page.nodes.iter().filter(|n| n.kind == "folder") {
                let mut saved = child.clone();
                saved.thumb.clear();
                update.execute(params![child.name, json!(saved).to_string(),key.source,child.raw]).map_err(sql_error)?;
            }
        }
    }
    let data = serde_json::to_value(page).map_err(|e| e.to_string())?;
    let bytes = serde_json::to_vec(&data).map_err(|e| e.to_string())?;
    if bytes.len() <= 256*1024 {
        let mut cache = PAGES.lock().map_err(|_| "目录缓存不可用")?;
        if cache.len() >= 64 { cache.pop_front(); }
        cache.push_back(PageEntry {key, at:Instant::now(), bytes: bytes.into()});
    }
    Ok(data)
}
