//! TMDB 响应的持久缓存：跨任务、跨媒体库复用同一份作品资料和图片。
//!
//! 位置：`<dataDir>/scrape-cache/tmdb/`，一个键一个 JSON 文件，写入先 `.tmp` 再 rename。
//! 键里带作品类型、ID、语言（以及季集和图片规格），换语言或规格自然读到不同条目；
//! 有效期内直接命中，过期后仍能读出来给离线展示用（[`TmdbCache::stale`]），
//! 显式刷新（强制刮削、手动刷新）会绕过有效期重新请求并覆盖旧条目。

use std::fs;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::scrape::cache::CACHE_DIR;

/// `scrape-cache` 下的子目录。
pub const TMDB_DIR: &str = "tmdb";
/// 作品详情（含背景图路径）的有效期。
pub const DETAIL_TTL: i64 = 24 * 60 * 60;
/// 搜索候选的有效期；结果会变，别留太久。
pub const SEARCH_TTL: i64 = 60 * 60;
/// 已下载图片映射的有效期；图片文件本身按内容哈希长期复用。
pub const IMAGE_TTL: i64 = 30 * 24 * 60 * 60;

#[derive(Serialize, Deserialize)]
struct Entry {
    at: i64,
    data: Value,
}

/// 一次图片查找的身份：作品、可选的季集、规格。
#[derive(Clone, Copy)]
pub struct Art<'a> {
    pub kind: &'a str,
    pub id: i64,
    pub season: Option<i32>,
    pub episode: Option<i32>,
    pub size: &'a str,
}

pub struct TmdbCache {
    dir: PathBuf,
}

impl TmdbCache {
    pub fn open(data_dir: &Path) -> Self {
        Self {
            dir: data_dir.join(CACHE_DIR).join(TMDB_DIR),
        }
    }

    /// 有效期内命中；过期条目仍留在磁盘上，交给 [`Self::stale`]。
    pub fn get(&self, key: &str, ttl: i64) -> Option<Value> {
        let entry = self.read(key)?;
        let age = now().saturating_sub(entry.at);
        // 时钟回拨时 age 为负，按“刚写入”处理。
        (age <= ttl).then_some(entry.data)
    }

    /// 不看有效期，只要写过就读出来；用于离线或请求失败时兜底。
    pub fn stale(&self, key: &str) -> Option<Value> {
        self.read(key).map(|entry| entry.data)
    }

    pub fn put(&self, key: &str, data: &Value) {
        let path = self.path(key);
        let Some(parent) = path.parent() else {
            return;
        };
        if fs::create_dir_all(parent).is_err() {
            return;
        }
        let entry = Entry {
            at: now(),
            data: data.clone(),
        };
        let Ok(bytes) = serde_json::to_vec(&entry) else {
            return;
        };
        let tmp = path.with_extension(format!("{}.tmp", std::process::id()));
        if fs::write(&tmp, &bytes).is_ok() && fs::rename(&tmp, &path).is_err() {
            let _ = fs::remove_file(&tmp);
        }
    }

    /// 删掉某个前缀下的条目（显式刷新、换匹配后清理旧作品）。
    pub fn invalidate(&self, prefix: &str) -> usize {
        let mut removed = 0;
        self.walk(&self.dir, prefix, &mut removed);
        removed
    }

    fn walk(&self, dir: &Path, prefix: &str, removed: &mut usize) {
        let Ok(entries) = fs::read_dir(dir) else {
            return;
        };
        for entry in entries.flatten() {
            let path = entry.path();
            if path.is_dir() {
                self.walk(&path, prefix, removed);
                continue;
            }
            let Some(key) = self.key_of(&path) else {
                continue;
            };
            if key.starts_with(prefix) && fs::remove_file(&path).is_ok() {
                *removed += 1;
            }
        }
    }

    fn key_of(&self, path: &Path) -> Option<String> {
        let rel = path.strip_prefix(&self.dir).ok()?.to_str()?;
        Some(rel.replace('\\', "/"))
    }

    fn read(&self, key: &str) -> Option<Entry> {
        let bytes = fs::read(self.path(key)).ok()?;
        serde_json::from_slice(&bytes).ok()
    }

    fn path(&self, key: &str) -> PathBuf {
        let mut path = self.dir.clone();
        let mut parts = key.split('/').peekable();
        while let Some(part) = parts.next() {
            if parts.peek().is_none() {
                path.push(format!("{part}.json"));
            } else {
                path.push(part);
            }
        }
        path
    }
}

/// 只保留文件系统安全的字符，避免语言、规格之类的输入带出目录。
fn clean(part: &str) -> String {
    part.chars()
        .take(32)
        .map(|c| {
            if c.is_ascii_alphanumeric() || matches!(c, '-' | '_') {
                c
            } else {
                '_'
            }
        })
        .collect()
}

fn fnv(value: &str) -> u64 {
    let mut hash = 0xcbf2_9ce4_8422_2325u64;
    for byte in value.as_bytes() {
        hash ^= u64::from(*byte);
        hash = hash.wrapping_mul(0x100_0000_01b3);
    }
    hash
}

pub fn details_key(kind: &str, id: i64, language: &str) -> String {
    format!("details/{}/{id}/{}", clean(kind), clean(language))
}

pub fn posters_key(kind: &str, id: i64) -> String {
    format!("posters/{}/{id}", clean(kind))
}

pub fn search_key(kind: &str, query: &str, year: Option<i32>, language: &str) -> String {
    let year = year.map(|y| y.to_string()).unwrap_or_default();
    format!(
        "search/{}/{:016x}/{}/{year}",
        clean(kind),
        fnv(query),
        clean(language)
    )
}

pub fn still_key(id: i64, season: i32, episode: i32, language: &str) -> String {
    format!("still/{id}/{season}/{episode}/{}", clean(language))
}

/// 图片映射按作品、季集和规格分开，换规格会重新下载而不是复用错尺寸的图。
pub fn image_key(art: &Art<'_>, path: &str) -> String {
    let slot = match (art.season, art.episode) {
        (Some(season), Some(episode)) => format!("s{season}e{episode}"),
        _ => "main".to_owned(),
    };
    format!(
        "image/{}/{}/{}/{:016x}",
        clean(art.kind),
        art.id,
        format_args!("{}{}", slot, clean(art.size)),
        fnv(path)
    )
}

fn now() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn temp_dir(tag: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "dvplayer-tmdb-{tag}-{}-{}",
            std::process::id(),
            now()
        ));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn reuses_entries_within_ttl_and_keeps_them_stale_after() {
        let dir = temp_dir("ttl");
        let cache = TmdbCache::open(&dir);
        let key = details_key("movie", 438631, "zh-CN");
        cache.put(&key, &json!({"id": 438631}));
        assert_eq!(cache.get(&key, DETAIL_TTL).unwrap()["id"], 438631);
        assert!(cache.get(&key, -1).is_none());
        assert_eq!(cache.stale(&key).unwrap()["id"], 438631);

        let mut entry: Entry = serde_json::from_slice(&fs::read(cache.path(&key)).unwrap()).unwrap();
        entry.at -= DETAIL_TTL + 1;
        fs::write(cache.path(&key), serde_json::to_vec(&entry).unwrap()).unwrap();
        assert!(cache.get(&key, DETAIL_TTL).is_none());
        assert_eq!(cache.stale(&key).unwrap()["id"], 438631);
    }
    #[test]
    fn shares_entries_across_instances() {
        let dir = temp_dir("shared");
        let key = details_key("movie", 603, "zh-CN");
        TmdbCache::open(&dir).put(&key, &json!({"id": 603}));
        let other = TmdbCache::open(&dir);
        assert_eq!(other.get(&key, DETAIL_TTL).unwrap()["id"], 603);
        assert_eq!(other.invalidate("details/movie/603"), 1);
        assert!(other.get(&key, DETAIL_TTL).is_none());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn scopes_keys_by_work_language_and_size() {
        let dir = temp_dir("keys");
        let cache = TmdbCache::open(&dir);
        cache.put(&details_key("tv", 1399, "zh-CN"), &json!({"a": 1}));
        assert!(cache.get(&details_key("tv", 1399, "en-US"), DETAIL_TTL).is_none());
        assert!(cache.get(&details_key("movie", 1399, "zh-CN"), DETAIL_TTL).is_none());

        let poster = Art {
            kind: "tv",
            id: 1399,
            season: None,
            episode: None,
            size: "w780",
        };
        cache.put(&image_key(&poster, "/a.jpg"), &json!({"path": "/x.jpg"}));
        let small = Art { size: "w342", ..poster };
        assert!(cache.get(&image_key(&small, "/a.jpg"), IMAGE_TTL).is_none());
        assert!(cache.get(&image_key(&poster, "/b.jpg"), IMAGE_TTL).is_none());
        assert!(cache.get(&image_key(&poster, "/a.jpg"), IMAGE_TTL).is_some());
        assert!(cache.stale(&still_key(1399, 1, 2, "zh-CN")).is_none());
    }

    #[test]
    fn invalidates_by_prefix() {
        let dir = temp_dir("invalidate");
        let cache = TmdbCache::open(&dir);
        cache.put(&details_key("tv", 1399, "zh-CN"), &json!({"id": 1399}));
        cache.put(&details_key("tv", 1399, "en-US"), &json!({"id": 1399}));
        cache.put(&posters_key("tv", 1399), &json!({"id": 1399}));
        cache.put(&details_key("tv", 1400, "zh-CN"), &json!({"id": 1400}));
        let removed = cache.invalidate("details/tv/1399/");
        assert_eq!(removed, 2);
        assert!(cache.stale(&details_key("tv", 1399, "zh-CN")).is_none());
        assert!(cache.stale(&posters_key("tv", 1399)).is_some());
        assert!(cache.stale(&details_key("tv", 1400, "zh-CN")).is_some());
        assert_eq!(cache.invalidate("posters/tv/1399"), 1);
        assert!(cache.stale(&posters_key("tv", 1399)).is_none());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn ignores_damaged_entries() {
        let dir = temp_dir("damaged");
        let cache = TmdbCache::open(&dir);
        let key = search_key("movie", "沙丘", Some(2021), "zh-CN");
        let path = cache.path(&key);
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        fs::write(&path, b"{not json").unwrap();
        assert!(cache.stale(&key).is_none());
        cache.put(&key, &json!({"items": []}));
        assert!(cache.stale(&key).is_some());
        let _ = fs::remove_dir_all(&dir);
    }
}
