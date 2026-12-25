use std::net::IpAddr;
use std::time::Duration;

use reqwest::redirect::Policy;
use reqwest::{Client, StatusCode, Url};
use serde::Deserialize;

use crate::web;

const LATEST: &str = "https://api.github.com/repos/gaboter/meshmap/releases/latest";
/// Вместо GitHub можно подставить свой сервер: так проверяют обновление без интернета.
const STAND_IN: &str = "MESHMAP_RELEASES";
const PATIENCE: Duration = Duration::from_secs(20);
const MAX_ANSWER: usize = 1024 * 1024;
const MAX_REDIRECTS: usize = 5;

type Version = [u32; 3];

/// Последний выпуск, в котором есть программа для Windows.
#[derive(Debug, Clone, PartialEq)]
pub struct Release {
    version: Version,
    pub url: Url,
    pub size: u64,
    pub sha256: Option<[u8; 32]>,
}

impl Release {
    pub fn is_newer(&self) -> bool {
        Some(self.version) > parse_version(env!("CARGO_PKG_VERSION"))
    }

    pub fn version(&self) -> String {
        self.version.map(|part| part.to_string()).join(".")
    }

    /// `None`: в выпуске нет файла для Windows.
    fn read(answer: &[u8]) -> Result<Option<Self>, String> {
        let Answer { tag_name, assets } = serde_json::from_slice(answer).map_err(|error| error.to_string())?;
        let version = tag_name.strip_prefix('v').and_then(parse_version).ok_or("непонятный номер версии")?;
        let name = format!("meshmap-{}-windows.exe", &tag_name[1..]);
        let Some(asset) = assets.into_iter().find(|asset| asset.name == name) else { return Ok(None) };
        let url = Url::parse(&asset.browser_download_url).map_err(|error| error.to_string())?;
        let sha256 = asset.digest.as_deref().and_then(parse_sha256);
        Ok(Some(Self { version, url, size: asset.size, sha256 }))
    }
}

#[derive(Deserialize)]
struct Answer {
    tag_name: String,
    assets: Vec<Asset>,
}

#[derive(Deserialize)]
struct Asset {
    name: String,
    browser_download_url: String,
    size: u64,
    digest: Option<String>,
}

/// `None`: выпусков для Windows ещё не было.
pub async fn latest() -> Result<Option<Release>, String> {
    let address = std::env::var(STAND_IN).unwrap_or_else(|_| LATEST.into());
    let address = Url::parse(&address).map_err(|error| error.to_string())?;
    let request = client()?.get(check(address)?).timeout(PATIENCE);
    let mut answer = request.send().await.map_err(web::explain)?;
    if answer.status() == StatusCode::NOT_FOUND {
        return Ok(None);
    }
    answer = answer.error_for_status().map_err(web::explain)?;
    let mut text = Vec::new();
    while let Some(chunk) = answer.chunk().await.map_err(web::explain)? {
        text.extend_from_slice(&chunk);
        if text.len() > MAX_ANSWER {
            return Err("ответ неожиданно большой".into());
        }
    }
    Release::read(&text)
}

/// Клиент, который и по перенаправлению не уйдёт на незащищённый адрес.
pub fn client() -> Result<Client, String> {
    let policy = Policy::custom(|attempt| {
        if attempt.previous().len() > MAX_REDIRECTS || !is_safe(attempt.url(), stands_in()) {
            attempt.error("лишнее или незащищённое перенаправление")
        } else {
            attempt.follow()
        }
    });
    web::client().connect_timeout(PATIENCE).redirect(policy).build().map_err(web::explain)
}

pub fn check(url: Url) -> Result<Url, String> {
    if is_safe(&url, stands_in()) { Ok(url) } else { Err("незащищённый адрес".into()) }
}

fn stands_in() -> bool {
    std::env::var_os(STAND_IN).is_some()
}

/// Без https можно только при проверке и только к этому же компьютеру.
fn is_safe(url: &Url, stands_in: bool) -> bool {
    let is_here = || url.host_str().and_then(|host| host.parse::<IpAddr>().ok()).is_some_and(|host| host.is_loopback());
    url.scheme() == "https" || stands_in && url.scheme() == "http" && is_here()
}

fn parse_version(text: &str) -> Option<Version> {
    let parts: Option<Vec<u32>> = text.split('.').map(|part| part.parse().ok()).collect();
    parts?.try_into().ok()
}

fn parse_sha256(digest: &str) -> Option<[u8; 32]> {
    let hex = digest.strip_prefix("sha256:").filter(|hex| hex.len() == 64 && hex.is_ascii())?;
    let mut sum = [0; 32];
    for (at, byte) in sum.iter_mut().enumerate() {
        *byte = u8::from_str_radix(&hex[at * 2..at * 2 + 2], 16).ok()?;
    }
    Some(sum)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn answer(tag: &str, file: &str, digest: &str) -> String {
        format!(
            r#"{{"tag_name":"{tag}","draft":false,"assets":[
                {{"name":"meshmap-9.10.0-android.apk","browser_download_url":"https://example.org/a.apk","size":7,"digest":null}},
                {{"name":"{file}","browser_download_url":"https://example.org/a.exe","size":42{digest}}}]}}"#
        )
    }

    fn read(tag: &str, file: &str, digest: &str) -> Result<Option<Release>, String> {
        Release::read(answer(tag, file, digest).as_bytes())
    }

    #[test]
    fn versions_compare_as_numbers() {
        let version = |text| parse_version(text).unwrap();
        assert!(version("0.10.0") > version("0.9.9"));
        assert!(version("1.0.0") > version("0.99.99"));
        assert_eq!(version("1.2.3"), [1, 2, 3]);
        for wrong in ["", "1.2", "1.2.3.4", "1.2.x", "1.2.3-beta"] {
            assert_eq!(parse_version(wrong), None, "{wrong}");
        }
        let release = |version| Release { version, url: Url::parse("https://example.org").unwrap(), size: 1, sha256: None };
        assert!(!release(version(env!("CARGO_PKG_VERSION"))).is_newer());
        assert!(!release([0, 0, 1]).is_newer());
        assert!(release([u32::MAX, 0, 0]).is_newer());
    }

    #[test]
    fn windows_file_is_found_among_others() {
        let digest = format!(r#","digest":"sha256:{}""#, "0f".repeat(32));
        let release = read("v9.10.0", "meshmap-9.10.0-windows.exe", &digest).unwrap().unwrap();
        assert_eq!((release.version().as_str(), release.size, release.sha256), ("9.10.0", 42, Some([15; 32])));
        assert_eq!(release.url.as_str(), "https://example.org/a.exe");
        assert_eq!(read("v9.10.0", "meshmap-9.9.0-windows.exe", &digest), Ok(None));
        assert!(read("nightly", "meshmap-9.10.0-windows.exe", &digest).is_err());
        assert!(Release::read(b"<html>").is_err());
    }

    #[test]
    fn unclear_digest_counts_as_none() {
        for digest in ["", r#","digest":null"#, r#","digest":"sha256:00""#, r#","digest":"md5:00""#] {
            assert_eq!(read("v9.10.0", "meshmap-9.10.0-windows.exe", digest).unwrap().unwrap().sha256, None, "{digest}");
        }
        assert_eq!(parse_sha256(&format!("sha256:{}", "zz".repeat(32))), None);
    }

    #[test]
    fn plain_http_is_only_for_checks_on_this_computer() {
        let is_safe = |url, stands_in| is_safe(&Url::parse(url).unwrap(), stands_in);
        assert!(is_safe("https://example.org", false));
        assert!(!is_safe("http://127.0.0.1:80", false));
        assert!(is_safe("http://127.0.0.1:80", true));
        assert!(!is_safe("http://example.org", true));
        assert!(!is_safe("file:///c:/a.exe", true));
    }
}
