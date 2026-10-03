//! Shared HTTP client: one connection pool, one proxy setting and one address policy for every request the
//! media engine makes, including HLS segments opened by the demuxer.

use std::io::Read;
use std::time::Duration;

use serde::Deserialize;
use ureq::config::Config;
use ureq::unversioned::transport::DefaultConnector;
use ureq::{Agent, Proxy, ResponseExt};

use super::resolver::PublicResolver;

const USER_AGENT: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Safari/537.36";

/// Network settings chosen by the player (proxy) or by tests (private addresses, plain http).
#[derive(Clone, Debug, Default, PartialEq, Eq, Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct NetConfig {
    /// `http://host:port`, `socks5://host:port` or `socks5h://host:port`; empty for a direct connection.
    pub proxy: String,
    pub allow_plain_http: bool,
    /// Only for local tests and single-player setups that serve files from the LAN on purpose.
    pub allow_private: bool,
}

#[derive(Debug)]
pub enum NetError {
    /// The URL or the address it points to is not allowed.
    Blocked(String),
    /// The server answered with an unexpected status.
    Status(u16),
    Io(String),
}

impl std::fmt::Display for NetError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            NetError::Blocked(reason) => write!(f, "blocked: {reason}"),
            NetError::Status(code) => write!(f, "HTTP {code}"),
            NetError::Io(message) => write!(f, "{message}"),
        }
    }
}

impl std::error::Error for NetError {}

/// A buffered response for API calls.
pub struct FetchResponse {
    pub status: u16,
    pub final_url: String,
    pub content_type: String,
    pub body: Vec<u8>,
}

/// A response body positioned at {@code start}.
pub struct RangeResponse {
    pub reader: Box<dyn Read + Send>,
    /// Offset of the first byte of this body within the whole resource.
    pub start: u64,
    /// Total size of the resource when the server told us.
    pub total: Option<u64>,
    /// Whether the server honoured the range request.
    pub partial: bool,
}

pub struct HttpClient {
    agent: Agent,
    config: NetConfig,
}

impl HttpClient {
    pub fn new(config: NetConfig) -> Result<Self, NetError> {
        let proxy = if config.proxy.trim().is_empty() {
            None
        } else {
            Some(Proxy::new(config.proxy.trim()).map_err(|e| NetError::Io(format!("bad proxy: {e}")))?)
        };
        let proxy_host = proxy.as_ref().map(|p| p.host().to_string());
        let agent_config = Config::builder()
            .proxy(proxy)
            .https_only(!config.allow_plain_http)
            .http_status_as_error(false)
            .max_redirects(5)
            .timeout_connect(Some(Duration::from_secs(8)))
            .timeout_recv_response(Some(Duration::from_secs(12)))
            .timeout_recv_body(Some(Duration::from_secs(12)))
            .user_agent(USER_AGENT)
            .build();
        let resolver = PublicResolver::new(proxy_host, config.allow_private);
        let agent = Agent::with_parts(agent_config, DefaultConnector::default(), resolver);
        Ok(HttpClient { agent, config })
    }

    pub fn config(&self) -> &NetConfig {
        &self.config
    }

    /// GET of bytes `start..=end` (or to the end). The Range header is always sent, even from 0, so the
    /// answer tells whether the server supports seeking: 206 means yes, 200 means no.
    pub fn get_range(&self, url: &str, headers: &[(String, String)], start: u64, end: Option<u64>) -> Result<RangeResponse, NetError> {
        let range = match end {
            Some(end) => format!("bytes={start}-{end}"),
            None => format!("bytes={start}-"),
        };
        let response = self.send(url, headers, Some(&range))?;
        let status = response.status().as_u16();
        let header = |name: &str| response.headers().get(name).and_then(|v| v.to_str().ok()).map(str::to_string);
        let (partial, total) = match status {
            206 => (true, header("content-range").and_then(|v| parse_content_range_total(&v))),
            200 => (false, header("content-length").and_then(|v| v.parse().ok())),
            other => return Err(NetError::Status(other)),
        };
        let reader = Box::new(response.into_body().into_reader());
        Ok(RangeResponse { reader, start: if partial { start } else { 0 }, total, partial })
    }

    /// Small whole-body GET for playlists and API calls, capped at `max_bytes`.
    pub fn get_text(&self, url: &str, headers: &[(String, String)], max_bytes: u64) -> Result<String, NetError> {
        let response = self.send(url, headers, None)?;
        let status = response.status().as_u16();
        if !(200..300).contains(&status) {
            return Err(NetError::Status(status));
        }
        let mut body = String::new();
        response.into_body().into_reader().take(max_bytes).read_to_string(&mut body).map_err(|e| NetError::Io(e.to_string()))?;
        Ok(body)
    }

    /// Generic request for resolver API calls. Returns status, final URL after redirects and up to
    /// `max_bytes` of body.
    pub fn fetch(&self, method: &str, url: &str, headers: &[(String, String)], body: Option<&[u8]>, max_bytes: u64)
                 -> Result<FetchResponse, NetError> {
        self.check_url(url)?;
        let response = match (method, body) {
            ("POST", Some(body)) => {
                let mut request = self.agent.post(url);
                for (name, value) in headers {
                    request = request.header(name.as_str(), value.as_str());
                }
                request.send(body)
            }
            ("GET", None) => {
                let mut request = self.agent.get(url);
                for (name, value) in headers {
                    request = request.header(name.as_str(), value.as_str());
                }
                request.call()
            }
            _ => return Err(NetError::Blocked(format!("unsupported request {method}"))),
        }
        .map_err(|e| NetError::Io(e.to_string()))?;
        let status = response.status().as_u16();
        let final_url = response.get_uri().to_string();
        let content_type = response.headers().get("content-type").and_then(|v| v.to_str().ok()).unwrap_or("").to_string();
        let mut bytes = Vec::new();
        response.into_body().into_reader().take(max_bytes).read_to_end(&mut bytes).map_err(|e| NetError::Io(e.to_string()))?;
        Ok(FetchResponse { status, final_url, content_type, body: bytes })
    }

    fn send(&self, url: &str, headers: &[(String, String)], range: Option<&str>) -> Result<ureq::http::Response<ureq::Body>, NetError> {
        self.check_url(url)?;
        let mut request = self.agent.get(url);
        for (name, value) in headers {
            request = request.header(name.as_str(), value.as_str());
        }
        if let Some(range) = range {
            request = request.header("Range", range);
        }
        request.call().map_err(|e| NetError::Io(e.to_string()))
    }

    fn check_url(&self, url: &str) -> Result<(), NetError> {
        let lower = url.get(..8).unwrap_or(url).to_ascii_lowercase();
        if lower.starts_with("https://") || (self.config.allow_plain_http && lower.starts_with("http://")) {
            Ok(())
        } else {
            Err(NetError::Blocked(format!("scheme not allowed in {}", redact(url))))
        }
    }
}

/// `bytes 0-99/1234` → 1234; `*` totals are unknown.
fn parse_content_range_total(value: &str) -> Option<u64> {
    value.rsplit('/').next()?.trim().parse().ok()
}

/// Drops the query string, which often carries signatures, before a URL reaches a log.
pub fn redact(url: &str) -> String {
    let base = url.split(['?', '#']).next().unwrap_or(url);
    base.chars().take(160).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn content_range_total_is_parsed() {
        assert_eq!(parse_content_range_total("bytes 0-99/1234"), Some(1234));
        assert_eq!(parse_content_range_total("bytes 0-99/*"), None);
    }

    #[test]
    fn redaction_removes_query() {
        assert_eq!(redact("https://rr1.googlevideo.com/videoplayback?sig=SECRET"), "https://rr1.googlevideo.com/videoplayback");
    }
}
