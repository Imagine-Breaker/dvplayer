use super::Node;
use crate::text::{is_release_word, normalize_key};
use regex_lite::Regex;
use std::sync::LazyLock;

macro_rules! rule {
    ($key:ident,$pattern:literal) => {
        static $key: LazyLock<Regex> =
            LazyLock::new(|| Regex::new($pattern).expect(stringify!($key)));
    };
}
rule!(
    ID,
    r"(?i)(?:^|[ {\[【(._-])tmdb(?:id)?[ :：=_-]+([0-9]{1,12})(?:$|[ }\]】)_.-])"
);
rule!(YEAR, r"((?:19|20)[0-9]{2})");
rule!(
    SEASON,
    r"(?i)^(?:(?:season|s)[ ._-]*([0-9]{1,2})|第?([零一二三四五六七八九十两0-9]{1,3})季|specials?|特别篇|特典)$"
);
rule!(
    EP,
    r"(?i)(?:^|[^a-z0-9])(?:s([0-9]{1,2})[ ._-]*e(?:p)?[ ._-]*([0-9]{1,4})|([0-9]{1,2})x([0-9]{1,3})|(?:ep?|episode)[ ._-]*([0-9]{1,4}))(?:[^0-9]|$)"
);
rule!(
    CN_EP,
    r"(?:第?([零一二三四五六七八九十两0-9]{1,3})季[ ._-]*)?第?([零一二三四五六七八九十两0-9]{1,4})[集话話]"
);
rule!(BRACKETS, r"\[([^\]]*)\]|【([^】]*)】");
rule!(
    NOISE,
    r"(?i)^(?:[0-9]{3,4}[pi]|[248]k|hdr10\+?|dovi|dolby|vision|dts.*|ddp.*|aac.*|h26[45].*|x26[45].*|h|10bit|bdrip|web-?dl|remux|bluray|atmos|hdtv|webrip|flac|国语|国粤双语|简繁|中字|内封|中英双字|中文字幕|简体中文|全集|全[0-9]+集|[0-9]{2}fps)(?:-.*)?$"
);
rule!(
    SPECIAL,
    r"(?i)(?:^|[^a-z])(?:ova|oad|sp|ncop|nced)(?:[^a-z]|$)|特别篇|特典|总集篇"
);
rule!(NUMBER, r"^\s*\[?([0-9]{1,3})(?:\]|\s|[._-]|$)");
rule!(
    EXTRAS,
    r"(?i)(?:^|[._ \-])(?:sample|trailer|extras|花絮|预告片)(?:[._ \-]|$)"
);

pub(super) fn extra(name: &str) -> bool {
    EXTRAS.is_match(name)
}
fn number(s: &str) -> Option<i32> {
    if let Ok(n) = s.parse() {
        return Some(n);
    }
    let digit = |s: &str| {
        "零一二三四五六七八九"
            .chars()
            .position(|c| s == c.to_string())
            .map(|n| n as i32)
    };
    if s == "两" {
        return Some(2);
    }
    if let Some((t, u)) = s.split_once('十') {
        return Some(
            10 * if t.is_empty() { 1 } else { digit(t)? }
                + if u.is_empty() { 0 } else { digit(u)? },
        );
    }
    digit(s)
}
fn folder_season(s: &str) -> Option<i32> {
    let c = SEASON.captures(s.trim())?;
    c.get(1)
        .or_else(|| c.get(2))
        .map_or(Some(0), |n| number(n.as_str()))
}
fn title(s: &str) -> String {
    let s = BRACKETS.replace_all(s, |c: &regex_lite::Captures<'_>| {
        let v = c.get(1).or_else(|| c.get(2)).unwrap().as_str();
        if v.contains("字幕")
            || v.contains("发布")
            || v.contains("压制")
            || v.contains("汉化")
            || v.ends_with("组")
            || v.contains("合集")
            || NOISE.is_match(v)
            || v.len() == 8 && v.bytes().all(|b| b.is_ascii_hexdigit())
            || v.to_ascii_lowercase().starts_with("imdb")
        {
            " ".to_owned()
        } else {
            format!(" {v} ")
        }
    });
    let words = s
        .split([' ', '.', '_', '（', '）', '(', ')', '【', '】', '[', ']'])
        .filter(|w| !w.is_empty());
    let mut clean = Vec::new();
    for w in words {
        if w == "-" {
            continue;
        }
        if NOISE.is_match(w) || is_release_word(w) {
            if !clean.is_empty() {
                break;
            }
            continue;
        }
        clean.push(w);
    }
    clean.join(" ").trim_matches(['-', ' ', '·']).to_owned()
}
#[derive(Default, Debug)]
pub(super) struct Hint {
    pub title: String,
    pub year: Option<i32>,
    pub season: Option<i32>,
    pub episode: Option<i32>,
    pub tmdb: Option<i64>,
    pub conflict: bool,
    pub alternate: String,
    pub kind: &'static str,
    pub season_dir: bool,
}
fn split(raw: &str) -> Hint {
    let mut h = Hint::default();
    for c in ID.captures_iter(raw) {
        let id = c[1].parse::<i64>().ok().filter(|n| *n > 0);
        h.conflict |= h.tmdb.is_some() && h.tmdb != id;
        h.tmdb = id;
    }
    let raw = ID.replace_all(raw, " ");
    let mut s = raw.as_ref();
    if let Some(c) = EP.captures(s) {
        let get = |i| c.get(i).and_then(|v| number(v.as_str()));
        h.season = get(1).or_else(|| get(3));
        h.episode = get(2).or_else(|| get(4)).or_else(|| get(5));
        let marker = c.get(0).unwrap();
        let boundary = marker.as_str().chars().next().unwrap();
        s = &s[..marker.start()
            + if boundary.is_ascii() {
                0
            } else {
                boundary.len_utf8()
            }];
    } else if let Some(c) = CN_EP.captures(s) {
        h.season = c.get(1).and_then(|v| number(v.as_str()));
        h.episode = number(&c[2]);
        s = &s[..c.get(0).unwrap().start()];
    }
    if let Some(y) = YEAR.captures_iter(s).filter_map(|c| c.get(1)).find(|y| {
        s[..y.start()].chars().any(char::is_alphanumeric)
            && !s[..y.start()].ends_with(|c: char| c.is_ascii_digit())
            && !s[y.end()..].starts_with(|c: char| c.is_ascii_digit())
    }) {
        h.year = number(y.as_str());
        s = &s[..y.start()];
    }
    h.title = title(s);
    h
}
fn generic(s: &str) -> bool {
    matches!(
        normalize_key(s).as_str(),
        "" | "movies"
            | "movie"
            | "tv"
            | "tvshows"
            | "shows"
            | "series"
            | "video"
            | "动漫"
            | "动画"
            | "剧集"
            | "美剧"
            | "电视剧"
            | "电影"
            | "影视"
            | "影视库"
            | "国产剧"
            | "新建文件夹"
            | "下载"
            | "资源"
            | "合集"
            | "经典电影"
            | "暂存"
            | "剧场版"
    ) || s.ends_with("合集")
        || s.ends_with("专区")
}
pub(super) fn classify(node: &Node, parent: &Node, ancestor: Option<&str>, mode: &str) -> Hint {
    if mode == "home" {
        return Hint {
            title: node.name.clone(),
            kind: "home",
            ..Default::default()
        };
    }
    let stem = node
        .name
        .rsplit_once('.')
        .map_or(node.name.as_str(), |v| v.0);
    let mut h = split(stem);
    let season = folder_season(&parent.name);
    h.season_dir = season.is_some();
    let folder = if h.season_dir {
        ancestor.unwrap_or("")
    } else {
        &parent.name
    };
    let f = split(folder);
    let special = SPECIAL.is_match(stem) && h.season.is_none() && season != Some(0);
    if h.season.is_some() && season.is_some() && h.season != season {
        h.conflict = true;
    }
    h.season = h.season.or(season);
    if h.episode.is_none() && (h.season.is_some() || mode == "tv") {
        h.episode = NUMBER.captures(stem).and_then(|c| number(&c[1]));
    }
    let tv = h.episode.is_some() || h.season.is_some() || mode == "tv";
    let use_folder = !generic(&f.title)
        && (f.tmdb.is_some()
            || h.season_dir
            || generic(&h.title)
            || h.title.chars().all(|c| c.is_ascii_digit()) && h.title.len() < 4
            || normalize_key(&h.title).starts_with(&normalize_key(&f.title))
            || f.year.is_some() && (h.year.is_none() || f.year == h.year));
    if h.tmdb.is_some() && f.tmdb.is_some() && h.tmdb != f.tmdb {
        h.conflict = true;
    }
    if use_folder {
        if h.year.is_some() && f.year.is_some() && h.year != f.year && !tv {
            h.conflict = true;
        }
        if !generic(&h.title) && h.title != f.title && !h.title.chars().all(|c| c.is_ascii_digit())
        {
            h.alternate = h.title;
        }
        h.title = f.title;
        h.year = f.year.or(h.year);
        h.conflict |= f.conflict;
    }
    h.tmdb = h.tmdb.or(f.tmdb);
    h.kind = if special || h.conflict || h.title.is_empty() && h.tmdb.is_none() {
        "unknown"
    } else if tv {
        "tv"
    } else if mode == "movie"
        || h.year.is_some()
        || h.tmdb.is_some()
        || matches!(folder.to_ascii_lowercase().as_str(), "电影" | "movies")
    {
        "movie"
    } else {
        "unknown"
    };
    if special || h.conflict {
        h.tmdb = None;
        h.title = stem.to_owned();
    }
    if h.title.is_empty() {
        h.title = stem.to_owned()
    }
    h
}
