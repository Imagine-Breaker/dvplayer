use super::*;
use serde::Deserialize;
use std::collections::HashSet;
use base64::Engine;

fn file_label(raw: &str) -> Option<String> {
    let (_, encoded) = raw.strip_prefix("f:")?.split_once(':')?;
    String::from_utf8(base64::engine::general_purpose::URL_SAFE_NO_PAD.decode(encoded).ok()?).ok()
}

pub(super) fn episode_coordinates(item: &MediaItem) -> Option<(i32,i32)> {
    let (season,episode) = (item.season_number?,item.episode_number?);
    (item.kind==MediaKind::Episode && season>=0 && episode>0).then_some((season,episode))
}

#[derive(Deserialize)]
struct Scope {
    query: String,
    sources: Vec<String>,
    libraries: Vec<String>,
    offset: usize,
    limit: usize,
}

#[derive(Serialize)]
pub(crate) struct Discovery {
    items: Vec<MediaItem>,
    total: usize,
    more: bool,
    errors: Vec<String>,
}

impl Entry {
    pub(super) fn cloud(&self) -> bool {
        matches!(self.source.kind(), "p115" | "quark")
    }

    // 用户选的是来源与库的并集。空的交集绝不能作为“不限范围”传给驱动。
    fn scoped(&self, hub: &MediaHub, scope: &Scope, page: usize) -> Result<(Vec<MediaItem>, bool)> {
        let all = (scope.sources.is_empty() && scope.libraries.is_empty()) || scope.sources.contains(&self.id);
        let query = scope.query.trim();
        if self.cloud() {
            let mut ids = Vec::new();
            if !all {
                ids = scope.libraries.iter().filter_map(|s| s.strip_prefix("catalog:")?.parse::<i64>().ok()).filter(|n| *n > 0).collect();
                if ids.is_empty() { return Ok((Vec::new(), false)); }
            }
            let rows = self.source.indexed_items(query, &ids, page * scope.limit, scope.limit)?;
            return Ok((rows, true));
        }
        if all && !query.is_empty() {
            let mut hits = hub.search_entry(self,query)?;
            let start = page * scope.limit;
            let more = hits.len() > start + scope.limit;
            hits.truncate(start + scope.limit);
            return Ok((hits.into_iter().skip(start).collect(), more));
        }
        let libraries = if all {
            self.source.libraries()?.into_iter().map(|l| l.id).collect::<Vec<_>>()
        } else {
            scope.libraries.iter().filter_map(|id| split(id).ok()).filter(|(src, _)| *src == self.id).map(|(_, id)| id.to_owned()).collect()
        };
        let mut rows = Vec::new();
        let mut more = false;
        for lib in libraries {
            let number = (page + 1) as i32;
            let count = scope.limit as i32;
            let batch = if query.is_empty() {
                self.source.items(&lib, number, count, &ListQuery::default())?
            } else {
                self.source.search_library(&lib, query, number, count)?
            };
            more |= batch.has_more();
            rows.extend(batch.items);
        }
        Ok((rows, more))
    }
}

impl MediaHub {
    pub(crate) fn discover(&self, payload: &str) -> Result<Discovery> {
        let scope: Scope = serde_json::from_str(payload).map_err(|_| MediaError::Other("搜索范围无效".into()))?;
        if !(1..=200).contains(&scope.limit) || scope.offset > 1_000_000 || scope.query.len() > 1024 || scope.libraries.len() > 256 {
            return Err(MediaError::Other("搜索范围或分页超出限制".into()));
        }
        let mut groups: Vec<Group> = Vec::new();
        let mut errors = Vec::new();
        let mut more = false;
        let mut seen = HashSet::new();
        let page = scope.offset / scope.limit;
        for chunk in self.entries.chunks(COLLECT_CONCURRENCY) {
            let results = std::thread::scope(|threads| {
                let handles: Vec<_> = chunk.iter().map(|e| threads.spawn(|| e.scoped(self, &scope, page))).collect();
                handles.into_iter().map(|h| h.join()).collect::<Vec<_>>()
            });
            for (entry, result) in chunk.iter().zip(results) {
                let Ok(Ok((mut rows, next))) = result else {
                    errors.push(format!("{}：暂时无法读取，请重试", entry.source.name()));
                    continue;
                };
                more |= if entry.cloud() { rows.len() >= scope.limit } else { next };
                if entry.offline && !rows.is_empty() {
                    errors.push(format!("{}：正在显示本机索引，联网后可播放", entry.source.name()));
                }
                let priority = self.entries.iter().position(|e| e.id == entry.id).unwrap();
                for item in &mut rows { promote_episode(item); }
                qualify_items(&entry.id, &mut rows);
                for item in rows {
                    if !seen.insert(item.id.clone()) { continue; }
                    let key = GroupKey::of(&item);
                    let candidate = Candidate { item, priority, source_id: entry.id.clone(), source_name: entry.source.name().into() };
                    if let Some(group) = groups.iter_mut().find_map(|g| g.key.absorb(&key).then_some(g)) {
                        group.push(candidate);
                    } else {
                        groups.push(Group::new(key, candidate));
                    }
                }
            }
        }
        for source in &scope.sources {
            if !self.entries.iter().any(|e| &e.id == source) { errors.push("部分来源未连接".into()); break; }
        }
        for g in &mut groups { g.sort(); }
        let items: Vec<_> = groups.into_iter().map(Group::finish).collect();
        Ok(Discovery { total: items.len(), items, more, errors })
    }

    pub(crate) fn current_versions(&self, id: &str) -> Result<Vec<ItemSource>> {
        let (entry,raw)=self.route(id)?;
        let detail=self.detail(id)?;
        let progress=if detail.is_watched==Some(true) {1.0} else {0.0};
        if matches!(detail.kind,MediaKind::Movie|MediaKind::Episode) && !entry.offline {
            let versions=self.version_rows(entry,raw,progress)?;
            if !versions.is_empty() { return Ok(versions); }
        }
        Ok(vec![ItemSource {item_id:id.into(),source_id:entry.id.clone(),source_name:entry.source.name().into(),
            label:if entry.offline {Some("离线，请重新连接".into())} else {file_label(raw)},
            progress,available:!entry.offline,resolution:detail.resolution}])
    }

    pub(super) fn discover_versions(&self, id: &str) -> Result<Vec<ItemSource>> {
        let (own, raw) = self.route(id)?;
        let detail = self.detail(id)?;
        if detail.kind == MediaKind::Episode {
            let versions = self.version_rows(own, raw, 0.0)?;
            return Ok(self.episode_versions(id, &detail, versions));
        }
        if detail.kind == MediaKind::Season { return Ok(Vec::new()); }
        let mut key = GroupKey::new(id, detail.kind, &detail.tmdb_id, &detail.imdb_id,
            detail.release_date.as_deref().and_then(crate::text::year_of), detail.episode_count);
        let mut candidates = vec![ItemSource {
            item_id: id.into(), source_id: own.id.clone(), source_name: own.source.name().into(),
            resolution: detail.resolution, progress: if detail.is_watched == Some(true) { 1.0 } else { 0.0 },
            available: true, label: if own.cloud() { file_label(raw) } else { None },
        }];
        if key.tmdb.is_some() || key.imdb.is_some() {
            // 云盘不走标题搜索：异名影片也能依靠本地索引反查，纠错后立即生效。
            if let Some(tmdb) = key.tmdb {
                for entry in self.entries.iter().filter(|e| e.cloud()) {
                    let Ok(mut hits) = entry.source.indexed_items(&format!("tmdb:{tmdb}"), &[], 0, 200) else { continue; };
                    qualify_items(&entry.id, &mut hits);
                    for mut hit in hits {
                        promote_episode(&mut hit);
                        if !key.absorb(&GroupKey::of(&hit)) { continue; }
                        let label = file_label(split(&hit.id)?.1);
                        candidates.push(ItemSource { item_id: hit.id, source_id: entry.id.clone(),
                            source_name: entry.source.name().into(), resolution: hit.resolution,
                            label, available: true, progress: hit.progress });
                    }
                }
            }
            if self.entries.len() > 1 && !detail.title.trim().is_empty() {
                if let Ok(found) = self.search(&detail.title) {
                    for group in found.items {
                        if !key.absorb(&GroupKey::of(&group)) { continue; }
                        for row in group.sources {
                            if row.item_id == id { candidates[0].progress = candidates[0].progress.max(row.progress); }
                            else { candidates.push(row); }
                        }
                    }
                }
            }
        }
        if candidates[0].progress == 0.0 && own.source.kind() == "fnos" {
            candidates[0].progress = live_progress(own.source.as_ref(), raw).unwrap_or(0.0);
        }
        let mut seen = HashSet::new();
        let mut rows = Vec::new();
        for mut row in candidates {
            if !seen.insert(row.item_id.clone()) { continue; }
            let (entry, raw) = self.route(&row.item_id)?;
            if entry.cloud() && row.label.is_none() { row.label = file_label(raw); }
            if entry.offline {
                row.available = false;
                row.label = Some("离线，请重新连接".into());
            }
            if detail.kind == MediaKind::Movie && !entry.offline {
                match self.version_rows(entry, raw, row.progress) {
                    Ok(versions) if !versions.is_empty() => { rows.extend(versions); continue; }
                    Err(_) => { row.available = false; row.label = Some("无法读取版本，请重试".into()); }
                    _ => {}
                }
            }
            rows.push(row);
        }
        Ok(rows)
    }

    // 只有明确父剧和完整季集坐标才允许跨源；S00 是有效的特别篇，未知季绝不补 1。
    fn episode_versions(&self, id: &str, detail: &MediaDetail, mut rows: Vec<ItemSource>) -> Vec<ItemSource> {
        let Some(mut parent) = detail.parent_id.clone() else { return rows; };
        let Ok(mut series) = self.detail(&parent) else { return rows; };
        if series.kind == MediaKind::Season {
            let Some(show) = series.parent_id else { return rows; };
            parent = show;
            let Ok(show) = self.detail(&parent) else { return rows; };
            series = show;
        }
        if series.kind != MediaKind::Series { return rows; }
        let query = ListQuery { kinds: vec!["episode".into()], recursive: true, sort: Some("episode".into()), ..Default::default() };
        let mut coords = None;
        for page in 1..=8 {
            let Ok(batch) = self.children(&parent,page,200,&query) else { return rows; };
            if let Some(target) = batch.items.iter().find(|v| v.id == id) {
                coords = episode_coordinates(target);
                break;
            }
            if !batch.has_more() { break; }
        }
        let Some(coords) = coords else { return rows; };
        let Ok(shows) = self.discover_versions(&parent) else { return rows; };
        let mut seen = HashSet::from([id.to_owned()]);
        if rows.is_empty() {
            if let Ok((own,raw)) = self.route(id) {
                rows.push(ItemSource { item_id:id.to_owned(),source_id:own.id.clone(),
                    source_name:own.source.name().into(),label:file_label(raw),resolution:detail.resolution.clone(),
                    progress:if detail.is_watched==Some(true) {1.0} else {0.0},available:!own.offline });
            }
        }
        for show in shows.into_iter().filter(|s| s.available && s.item_id != parent).take(32) {
            for page in 1..=8 {
                let Ok(batch) = self.children(&show.item_id,page,200,&query) else { break; };
                let more = batch.has_more();
                let mut matched = false;
                for item in batch.items {
                    if episode_coordinates(&item) != Some(coords) { continue; }
                    matched = true;
                    if !seen.insert(item.id.clone()) { continue; }
                    let route_id = item.id.clone();
                    let Ok((entry,raw)) = self.route(&route_id) else { continue; };
                    let label = file_label(raw);
                    match self.version_rows(entry,raw,item.progress) {
                        Ok(extra) if extra.is_empty() => rows.push(ItemSource { source_id:entry.id.clone(),
                            source_name:entry.source.name().into(),label,item_id:item.id,
                            progress:item.progress,resolution:item.resolution,available:!entry.offline }),
                        Ok(extra) => rows.extend(extra),
                        Err(_) => rows.push(ItemSource { source_id:entry.id.clone(),source_name:entry.source.name().into(),
                            label:Some("暂时无法读取此集版本".into()),item_id:item.id,progress:item.progress,
                            resolution:item.resolution,available:false }),
                    }
                }
                if matched || !more { break; }
            }
        }
        rows
    }

    fn version_rows(&self, entry: &Entry, raw: &str, progress: f64) -> Result<Vec<ItemSource>> {
        let mut versions = entry.source.versions(raw)?;
        let single = versions.len() == 1;
        for version in &mut versions {
            version.item_id = qualify(&entry.id, &version.item_id);
            version.source_id.clone_from(&entry.id);
            version.available &= !entry.offline;
            version.source_name = entry.source.name().into();
            if single { version.progress = version.progress.max(progress); }
        }
        Ok(versions)
    }
}
