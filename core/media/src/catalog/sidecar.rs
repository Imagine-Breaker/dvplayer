use super::*;
use crate::scrape::{
    cache::{FileKind, ScrapeCache},
    nfo,
};

pub(super) fn init(db: &Connection) -> Res<()> {
    db.execute_batch("CREATE TABLE IF NOT EXISTS sidecar(root INTEGER NOT NULL REFERENCES root ON DELETE CASCADE,parent TEXT NOT NULL,raw TEXT NOT NULL,name TEXT NOT NULL,node TEXT NOT NULL,seen INTEGER NOT NULL,cached TEXT,PRIMARY KEY(root,parent,raw));CREATE INDEX IF NOT EXISTS sidecar_names ON sidecar(root,parent,name,seen);").map_err(sql_error)
}
pub(super) fn record(
    db: &Connection,
    root: i64,
    parent: &Node,
    epoch: i64,
    nodes: &[Node],
) -> Res<()> {
    for n in nodes
        .iter()
        .filter(|n| matches!(n.kind.as_str(), "nfo" | "image"))
    {
        db.prepare_cached("INSERT INTO sidecar(root,parent,raw,name,node,seen) VALUES(?,?,?,?,?,?) ON CONFLICT(root,parent,raw) DO UPDATE SET name=excluded.name,node=excluded.node,seen=excluded.seen,cached=CASE WHEN sidecar.node=excluded.node THEN cached END").map_err(sql_error)?.execute(params![root,parent.raw,n.raw,n.name.to_lowercase(),json!(n).to_string(),epoch]).map_err(sql_error)?;
    }
    Ok(())
}
fn parse(bytes: &[u8]) -> Res<Value> {
    use quick_xml::events::Event;
    if bytes.len() as u64 > nfo::MAX_NFO_BYTES {
        return Err("NFO 太大".into());
    }
    let xml = std::str::from_utf8(bytes).map_err(|_| "NFO 不是 UTF-8 文本")?;
    let mut reader = quick_xml::Reader::from_str(xml);
    let mut depth = 0;
    let mut count = 0;
    loop {
        count += 1;
        if count > 16000 {
            return Err("NFO 节点过多".into());
        }
        match reader.read_event() {
            Ok(Event::DocType(_)) | Err(_) => return Err("NFO 结构无效或包含外部声明".into()),
            Ok(Event::Start(_)) => {
                depth += 1;
                if depth > 32 {
                    return Err("NFO 嵌套过深".into());
                }
            }
            Ok(Event::End(_)) => depth -= 1,
            Ok(Event::Eof) if depth == 0 => break,
            Ok(Event::Eof) => return Err("NFO 数据不完整".into()),
            Ok(Event::Text(t)) if t.len() > 32768 => return Err("NFO 字段过长".into()),
            _ => {}
        }
    }
    let m = nfo::parse(xml, Path::new(""), Path::new(""));
    if m.is_empty() {
        return Err("NFO 中没有可用资料".into());
    }
    Ok(
        json!({"title":m.title,"year":m.year,"overview":m.overview,"rating":m.rating,"tmdbId":m.tmdb_id}),
    )
}
fn fetch(
    db: &Connection,
    req: &Request,
    cache: &ScrapeCache,
    root: i64,
    parent: &str,
    epoch: i64,
    name: &str,
) -> Res<Option<Value>> {
    let row: Option<(String, Option<String>)> = db
        .query_row(
            "SELECT node,cached FROM sidecar WHERE root=? AND parent=? AND seen=? AND name=?",
            params![root, parent, epoch, name],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .optional()
        .map_err(sql_error)?;
    let Some((encoded, cached)) = row else {
        return Ok(None);
    };
    if let Some(v) = cached.and_then(|s| serde_json::from_str::<Value>(&s).ok()) {
        if v["poster"].as_str().is_none_or(|s| Path::new(s).is_file()) {
            return Ok(Some(v));
        }
    }
    let n: Node = serde_json::from_str(&encoded).map_err(|_| "侧车记录损坏")?;
    let bytes = crate::cloud::source::catalog_sidecar(source(&req.sources, &n.source)?, &n)?;
    let v = if n.kind == "nfo" {
        parse(&bytes)?
    } else {
        let ext = if bytes.starts_with(b"\xff\xd8\xff") {
            "jpg"
        } else if bytes.starts_with(b"\x89PNG\r\n\x1a\n") {
            "png"
        } else if bytes.starts_with(b"RIFF") && bytes.get(8..12) == Some(b"WEBP") {
            "webp"
        } else {
            return Err("侧车海报格式无效".into());
        };
        let file = cache
            .store_bytes(FileKind::Poster, &bytes, ext)
            .ok_or("侧车海报缓存失败")?;
        let path = cache.absolute_path(&file);
        if !path.is_file() {
            return Err("侧车海报写入失败".into());
        }
        json!({"poster":path})
    };
    db.execute(
        "UPDATE sidecar SET cached=? WHERE root=? AND parent=? AND raw=? AND seen=?",
        params![v.to_string(), root, parent, n.raw, epoch],
    )
    .map_err(sql_error)?;
    Ok(Some(v))
}
pub(super) fn lookup(
    db: &Connection,
    req: &Request,
    root: i64,
    asset: i64,
    prefs: &Value,
    cache: &ScrapeCache,
) -> Res<Value> {
    let (parent,epoch,name,kind,ancestor,single):(String,i64,String,String,Option<String>,bool)=db.query_row("SELECT m.parent,m.seen,json_extract(a.node,'$.name'),m.kind,h.ancestor,NOT EXISTS(SELECT 1 FROM member x WHERE x.root=m.root AND x.parent=m.parent AND x.asset<>m.asset AND x.missing=0) FROM member m JOIN asset a ON m.asset=a.id LEFT JOIN catalog_hint h ON h.root=m.root AND h.asset=m.asset WHERE m.root=? AND m.asset=?",[root,asset],|r|Ok((r.get(0)?,r.get(1)?,r.get(2)?,r.get(3)?,r.get(4)?,r.get(5)?))).map_err(sql_error)?;
    let stem = name
        .rsplit_once('.')
        .map_or(name.as_str(), |v| v.0)
        .to_lowercase();
    let mut result = json!({});
    let mut dirs = vec![parent.as_str()];
    if let Some(a) = ancestor.as_deref() {
        dirs.push(a)
    }
    for dir in dirs {
        let exists: bool = db
            .query_row(
                "SELECT EXISTS(SELECT 1 FROM sidecar WHERE root=? AND parent=? AND seen=?)",
                params![root, dir, epoch],
                |r| r.get(0),
            )
            .map_err(sql_error)?;
        if !exists {
            continue;
        }
        let get = |s: &str| fetch(db, req, cache, root, dir, epoch, s);
        if prefs["nfo"] != false {
            let mut names = Vec::new();
            if dir == parent {
                names.push(format!("{stem}.nfo"));
            }
            if kind == "tv" {
                names.push("tvshow.nfo".into())
            } else if single {
                names.push("movie.nfo".into())
            }
            for name in names {
                if let Some(v) = get(&name)? {
                    let episode = kind == "tv" && name != "tvshow.nfo";
                    for field in ["title", "year", "tmdbId", "rating", "overview"] {
                        if !v[field].is_null() && (!episode || field == "overview") {
                            result[field] = v[field].clone()
                        }
                    }
                    if !episode {
                        break;
                    }
                }
            }
        }
        if prefs["localPoster"] != false && result["poster"].is_null() {
            let mut stems = vec![format!("{stem}-poster"), stem.clone()];
            if single || kind == "tv" && (ancestor.is_some() || result["tmdbId"].is_string()) {
                stems.extend(["poster".into(), "folder".into()])
            }
            'found: for base in stems {
                for ext in ["jpg", "png", "jpeg", "webp"] {
                    if let Some(v) = get(&format!("{base}.{ext}"))? {
                        result["poster"] = v["poster"].clone();
                        break 'found;
                    }
                }
            }
        }
    }
    Ok(result)
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn parses_only_bounded_local_metadata() {
        assert_eq!(
            parse(b"<movie><title>Dune</title><year>2021</year></movie>").unwrap()["year"],
            2021
        );
        assert!(parse(b"<!DOCTYPE movie SYSTEM 'https://example.org/a'><movie/>").is_err());
        assert!(parse("<a>".repeat(34).as_bytes()).is_err());
        assert!(parse(b"<movie><title>bad").is_err());
    }
}
