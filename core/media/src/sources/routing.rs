//! 版本路由：条目 id 后追加一个不透明选择器，用来精确到服务器里的某个
//! 媒体版本 / 分段，同时不破坏既有的「裸 id」语义。
//!
//! 格式 `<raw>~<key>=<value>&...`，值按 RFC 3986 编码。四个源的条目 id 都是
//! 数字或十六进制 GUID，不会含 `~`；聚合层按第一个 `:` 拆源前缀，所以后缀
//! 能原样穿过 Hub。格式不完整（空裸 id、空选择器）时一律当裸 id，绝不猜。

use crate::error::{percent_decode, percent_encode};

const SEP: char = '~';

/// 拆出裸条目 id 与选择器。
pub(crate) fn split(id: &str) -> (&str, Option<&str>) {
    match id.split_once(SEP) {
        Some((base, selector)) if !base.is_empty() && !selector.is_empty() => (base, Some(selector)),
        _ => (id, None),
    }
}

/// 裸条目 id（服务器 API 只认这一段）。
pub(crate) fn base(id: &str) -> &str {
    split(id).0
}

/// 读取选择器里的一个键；同名键取第一个。
pub(crate) fn field(selector: Option<&str>, key: &str) -> Option<String> {
    selector?.split('&').find_map(|pair| {
        let (name, value) = pair.split_once('=')?;
        (name == key).then(|| percent_decode(value))
    })
}

/// 把键值对拼回条目 id；空值不写，没有可写项时原样返回裸 id。
pub(crate) fn route(base: &str, pairs: &[(&str, &str)]) -> String {
    let mut out = String::with_capacity(base.len() + 24);
    out.push_str(base);
    let mut first = true;
    for (key, value) in pairs.iter().filter(|(_, value)| !value.is_empty()) {
        out.push(if first { SEP } else { '&' });
        first = false;
        out.push_str(key);
        out.push('=');
        out.push_str(&percent_encode(value));
    }
    if first {
        base.to_string()
    } else {
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn selector_roundtrips_values_the_server_uses_verbatim() {
        let routed = route("ep-1", &[("media", "m 1/x"), ("part", "3")]);
        assert_eq!(split(&routed), ("ep-1", Some("media=m%201%2Fx&part=3")));
        assert_eq!(field(split(&routed).1, "media").as_deref(), Some("m 1/x"));
        assert_eq!(field(split(&routed).1, "part").as_deref(), Some("3"));
        assert_eq!(field(split(&routed).1, "absent"), None);
    }

    #[test]
    fn bare_and_malformed_ids_stay_whole() {
        assert_eq!(split("12345"), ("12345", None));
        assert_eq!(base("12345"), "12345");
        assert_eq!(split("12345~"), ("12345~", None));
        assert_eq!(split("~media=x"), ("~media=x", None));
        assert_eq!(route("12345", &[("media", "")]), "12345");
    }
}
