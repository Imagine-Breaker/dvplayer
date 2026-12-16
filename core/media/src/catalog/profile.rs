use super::*;
use crate::cloud::{json_bool, json_u64, p115, quark, read_limited, source::CredentialFile};
use base64::Engine;
use std::{collections::HashMap, sync::{LazyLock, Mutex}, time::Instant};

// 仅缓存展示字段，不落盘 Cookie、头像地址或完整接口响应。换凭据即换缓存键。
struct Cached {
    profile: Value,
    identity_at: Instant,
    capacity_at: Instant,
}
static PROFILES: LazyLock<Mutex<HashMap<[u8; 32], Cached>>> = LazyLock::new(Default::default);

fn text<'a>(body: &'a Value, keys: &[&str]) -> Option<&'a str> {
    keys.iter().find_map(|k| body[k].as_str().map(str::trim).filter(|t| !t.is_empty() && t.len() <= 512))
}

fn find<'a>(value: &'a Value, keys: &[&str], depth: u8) -> Option<&'a Value> {
    if depth > 4 { return None; }
    if let Value::Array(items) = value {
        return items.iter().find_map(|child| find(child, keys, depth + 1));
    }
    let object = value.as_object()?;
    for key in keys {
        if let Some(found) = object.get(*key).filter(|v| !v.is_null()) {
            return Some(found);
        }
    }
    object.values().find_map(|child| {
        (child.is_object() || child.is_array()).then(|| find(child, keys, depth + 1)).flatten()
    })
}

fn find_text<'a>(value: &'a Value, keys: &[&str]) -> Option<&'a str> {
    find(value, keys, 0)
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|text| !text.is_empty() && text.len() <= 512)
}

fn picture(address: &str, kind: &str, proxy: &str) -> Option<String> {
    let parsed = url::Url::parse(address).ok()?;
    let allowed = |url: &url::Url| {
        let Some(host) = url.domain() else { return false; };
        let domains: &[&str] = if kind == "p115" { &["115.com", "115cdn.com"] } else { &["quark.cn", "uc.cn", "alicdn.com"] };
        url.scheme() == "https" && url.username().is_empty() && url.password().is_none() && url.port().is_none()
            && domains.iter().any(|d| host == *d || host.strip_suffix(d).is_some_and(|p| p.ends_with('.')))
    };
    if !allowed(&parsed) { return None; }
    let mut http = reqwest::blocking::Client::builder().redirect(reqwest::redirect::Policy::limited(2)).timeout(Duration::from_secs(6));
    if !proxy.is_empty() { http = http.proxy(reqwest::Proxy::all(proxy).ok()?); }
    let response = http.build().ok()?.get(parsed).send().ok()?;
    if !response.status().is_success() || !allowed(response.url()) { return None; }
    let bytes = read_limited(response, 512 * 1024).ok()?;
    if !bytes.starts_with(b"\xff\xd8\xff") && !bytes.starts_with(b"\x89PNG\r\n\x1a\n")
        && !(bytes.len() >= 12 && &bytes[0..4] == b"RIFF" && &bytes[8..12] == b"WEBP") { return None; }
    Some(base64::engine::general_purpose::STANDARD.encode(bytes))
}

fn apply_identity(out: &mut Value, data: &Value, config: &SourceConfig) {
    let name = find_text(data, &["nickname", "user_name", "uname", "userName", "name"])
        .filter(|name| !name.contains('*'));
    if let Some(name) = name {
        out["name"] = json!(name);
    }
    let vip = find(data, &["is_vip", "vip"], 0);
    out["vip"] = json!(json_bool(vip));
    let membership = find_text(data, &["level_name", "vip_name", "vip_type_name", "member_type", "member_name", "vip_name_text"]);
    if let Some(value) = membership {
        out["membership"] = json!(value);
    } else if out["vip"].as_bool() == Some(true) {
        out["membership"] = json!("VIP 会员");
    }
    let avatar = find_text(data, &["user_face_l", "user_face_m", "user_face_s", "user_face", "avatar_url", "face", "avatar", "face_url", "headimg"]);
    if let Some(address) = avatar {
        if let Some(bytes) = picture(address, &config.kind, &config.proxy) {
            out["avatar"] = json!(bytes);
        }
    }
}

fn capacity(value: &Value) -> Option<(u64, u64)> {
    let row = value.get("data").unwrap_or(value);
    let info = row.get("space_info")
        .or_else(|| row.get("rt_space_info"))
        .unwrap_or(row);
    let used = json_u64(info.pointer("/all_use/size").or_else(|| info.get("use_capacity")))?;
    let total = json_u64(info.pointer("/all_total/size").or_else(|| info.get("total_capacity")))?;
    (total > 0).then_some((used, total))
}

pub(super) fn profile(request: &Request, q: &Value) -> Res<Value> {
    use sha2::{Digest, Sha256};
    let config = source(&request.sources, q["source"].as_str().ok_or("请选择网盘")?)?;
    let credentials = CredentialFile::parse(&config.credential).map_err(|_| "请重新登录网盘")?;
    if credentials.kind != config.kind { return Err("请重新登录网盘".into()); }
    let key: [u8; 32] = Sha256::digest(config.credential.as_bytes()).into();
    let now = Instant::now();
    let (mut out, identity_at) = {
        let mut cache = PROFILES.lock().map_err(|_| "账号资料缓存不可用")?;
        cache.retain(|_, c| c.identity_at.elapsed() < Duration::from_secs(86400));
        match cache.get(&key).filter(|_| q["refresh"] != true) {
            Some(c) if c.capacity_at.elapsed() < Duration::from_secs(21600) => return Ok(c.profile.clone()),
            Some(c) => (c.profile.clone(), Some(c.identity_at)),
            None => (json!({"name":credentials.account,"userId":credentials.user_id}), None),
        }
    };
    let quota = if config.kind == "p115" {
        let opts = p115::P115Options { proxy:config.proxy.clone(), ..Default::default() };
        let endpoints = opts.endpoints.clone();
        let cred = p115::Credential::parse(&credentials.cookie).map_err(|_| "请重新登录 115")?;
        let client = p115::P115::with_credential(cred,opts).map_err(|e| e.to_string())?;
        if identity_at.is_none() {
            match client.get_json(&format!("{}/", endpoints.my), &[("ct", "ajax".into()), ("ac", "nav".into())], true, true) {
                Ok(data) => {
                    let info = data.get("data").unwrap_or(&data);
                    apply_identity(&mut out, info, config);
                    if let Some((used, total)) = capacity(info) {
                        out["used"] = json!(used);
                        out["total"] = json!(total);
                    }
                }
                Err(e) if matches!(e.kind(), crate::cloud::CloudErrorKind::ProviderChanged |
                    crate::cloud::CloudErrorKind::InvalidResponse | crate::cloud::CloudErrorKind::NotFound) =>
                    out["warning"] = json!("暂时无法读取头像和会员资料"),
                Err(e) => return Err(e.to_string()),
            }
        }
        client.get_json(&format!("{}/files/index_info",endpoints.webapi), &[("count_space_nums","0".into())], true, true)
    } else {
        let opts = quark::QuarkOptions { proxy:config.proxy.clone(), ..Default::default() };
        let endpoints = opts.endpoints.clone();
        let cred = quark::Credential::parse(&credentials.cookie).map_err(|_| "请重新登录夸克网盘")?;
        let client = quark::Quark::with_credential(cred, opts).map_err(|e| e.to_string())?;
        if identity_at.is_none() {
            let data = client.api_get_unchecked(&format!("{}/account/info",endpoints.pan), &[("fr","pc".into()),("platform","pc".into())]).map_err(|e| e.to_string())?;
            apply_identity(&mut out,&data["data"],config);
        }
        client.api_json(reqwest::Method::GET,&format!("{}/1/clouddrive/member",endpoints.drive),&[("pr","ucpro".into()),("fr","pc".into())],None,true)
    };
    match quota {
        Ok(data) => {
            if let Some((used,total)) = capacity(&data) { out["used"] = json!(used); out["total"] = json!(total); }
            if let Some(v) = text(&data["data"], &["member_type", "member_name"]) { out["membership"] = json!(v); }
        }
        Err(_) => { out["warning"] = json!("容量暂时无法刷新"); }
    }
    let mut cache = PROFILES.lock().map_err(|_| "账号资料缓存不可用")?;
    if cache.len() >= 32 { cache.clear(); }
    cache.insert(key, Cached { profile: out.clone(), identity_at: identity_at.unwrap_or(now), capacity_at: now });
    Ok(out)
}

#[test]
fn capacities_do_not_invent_unknown_values() {
    assert_eq!(capacity(&json!({"data":{"space_info":{"all_total":{"size":"128"},"all_use":{"size":42}}}})), Some((42,128)));
    assert_eq!(capacity(&json!({"data":{"total_capacity":128,"use_capacity":0}})),Some((0,128)));
    assert_eq!(capacity(&json!({"total_capacity":100})),None);
    assert!(picture("https://115.com.example.org/a", "p115", "").is_none());
}
