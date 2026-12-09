//! DNS over HTTPS, used when the system resolver fails or answers only with addresses that cannot be the real
//! host (a common way providers block sites). The providers are reached by IP, so this needs no DNS itself.

use std::collections::HashMap;
use std::io::Read;
use std::net::IpAddr;
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

use serde::Deserialize;
use ureq::Agent;
use ureq::config::Config;

const PROVIDERS: [&str; 2] = ["https://1.1.1.1/dns-query", "https://8.8.8.8/resolve"];
const CACHE_FOR: Duration = Duration::from_secs(300);
const MAX_ANSWER_BYTES: u64 = 64 * 1024;

#[derive(Deserialize)]
struct Reply {
    #[serde(rename = "Answer", default)]
    answer: Vec<Record>,
}

#[derive(Deserialize)]
struct Record {
    #[serde(rename = "type")]
    kind: u16,
    data: String,
}

fn agent() -> &'static Agent {
    static AGENT: OnceLock<Agent> = OnceLock::new();
    AGENT.get_or_init(|| {
        Config::builder()
            .timeout_global(Some(Duration::from_secs(4)))
            .http_status_as_error(false)
            .build()
            .into()
    })
}

fn cache() -> &'static Mutex<HashMap<String, (Instant, Vec<IpAddr>)>> {
    static CACHE: OnceLock<Mutex<HashMap<String, (Instant, Vec<IpAddr>)>>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

/// IPv4 and IPv6 addresses of `host`, empty when no provider answered.
pub fn lookup(host: &str) -> Vec<IpAddr> {
    let host = host.trim_end_matches('.').to_ascii_lowercase();
    if !is_hostname(&host) {
        return Vec::new();
    }
    if let Some((at, addrs)) = cache().lock().unwrap_or_else(|p| p.into_inner()).get(&host) {
        if at.elapsed() < CACHE_FOR {
            return addrs.clone();
        }
    }
    for provider in PROVIDERS {
        let mut addrs = query(provider, &host, "A");
        addrs.extend(query(provider, &host, "AAAA"));
        if !addrs.is_empty() {
            log::info!("Resolved {host} over HTTPS");
            let mut cache = cache().lock().unwrap_or_else(|p| p.into_inner());
            cache.retain(|_, (at, _)| at.elapsed() < CACHE_FOR);
            cache.insert(host, (Instant::now(), addrs.clone()));
            return addrs;
        }
    }
    Vec::new()
}

fn query(provider: &str, host: &str, kind: &str) -> Vec<IpAddr> {
    let url = format!("{provider}?name={host}&type={kind}");
    let response = match agent().get(&url).header("accept", "application/dns-json").call() {
        Ok(response) if response.status().as_u16() == 200 => response,
        Ok(response) => {
            log::debug!("{provider} answered HTTP {}", response.status());
            return Vec::new();
        }
        Err(e) => {
            log::debug!("{provider} unreachable: {e}");
            return Vec::new();
        }
    };
    let mut body = String::new();
    if response.into_body().into_reader().take(MAX_ANSWER_BYTES).read_to_string(&mut body).is_err() {
        return Vec::new();
    }
    parse(&body)
}

/// Addresses from a JSON DNS answer; CNAME and other records are skipped.
fn parse(body: &str) -> Vec<IpAddr> {
    let Ok(reply) = serde_json::from_str::<Reply>(body) else {
        return Vec::new();
    };
    reply
        .answer
        .into_iter()
        .filter(|r| r.kind == 1 || r.kind == 28)
        .filter_map(|r| r.data.parse().ok())
        .collect()
}

/// Only plain host names go into the query string.
fn is_hostname(host: &str) -> bool {
    !host.is_empty()
        && host.len() <= 253
        && host.contains('.')
        && host.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'.')
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn answer_records_become_addresses() {
        let body = r#"{"Status":0,"Answer":[
            {"name":"www.youtube.com","type":5,"data":"youtube-ui.l.google.com."},
            {"name":"youtube-ui.l.google.com","type":1,"data":"142.250.74.110"},
            {"name":"youtube-ui.l.google.com","type":28,"data":"2a00:1450:4001:82b::200e"}]}"#;

        let addrs = parse(body);

        assert_eq!(addrs.len(), 2);
        assert_eq!(addrs[0], "142.250.74.110".parse::<IpAddr>().unwrap());
    }

    #[test]
    fn empty_or_broken_answers_yield_nothing() {
        assert!(parse(r#"{"Status":3}"#).is_empty());
        assert!(parse("<html>").is_empty());
    }

    #[test]
    fn only_host_names_are_queried() {
        assert!(is_hostname("rr3.googlevideo.com"));
        assert!(!is_hostname("evil.com&type=TXT"));
        assert!(!is_hostname("localhost"));
    }
}

#[cfg(test)]
mod live {
    /// Needs the internet: `cargo test --release -- --ignored doh`.
    #[test]
    #[ignore]
    fn doh_resolves_a_real_host() {
        assert!(!super::lookup("www.youtube.com").is_empty());
    }
}
