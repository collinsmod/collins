//! DNS resolution that only ever yields public addresses, with DNS over HTTPS as a fallback.
//!
//! ureq connects to exactly the addresses a resolver returns, so filtering here closes the DNS-rebinding gap:
//! there is no second lookup between the check and the connection. Redirects go through the same resolver.

use std::fmt;
use std::net::{IpAddr, SocketAddr};

use ureq::config::Config;
use ureq::http::Uri;
use ureq::unversioned::resolver::{DefaultResolver, ResolvedSocketAddrs, Resolver};
use ureq::unversioned::transport::NextTimeout;

use super::address::is_public;
use super::doh;

pub struct PublicResolver {
    inner: DefaultResolver,
    /// The configured proxy may legitimately live on localhost (a local VPN client), so it is exempt.
    proxy_host: Option<String>,
    allow_private: bool,
}

impl PublicResolver {
    pub fn new(proxy_host: Option<String>, allow_private: bool) -> Self {
        PublicResolver { inner: DefaultResolver::default(), proxy_host, allow_private }
    }
}

impl fmt::Debug for PublicResolver {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("PublicResolver").field("proxy_host", &self.proxy_host).finish()
    }
}

impl Resolver for PublicResolver {
    fn resolve(&self, uri: &Uri, config: &Config, timeout: NextTimeout) -> Result<ResolvedSocketAddrs, ureq::Error> {
        let host = uri.host().unwrap_or_default();
        let system = self.inner.resolve(uri, config, timeout);
        if self.allow_private || self.proxy_host.as_deref() == Some(host) {
            return system;
        }
        let mut public = self.inner.empty();
        public.truncate(0);
        if let Ok(resolved) = &system {
            for addr in resolved.iter().filter(|a| is_public(a.ip())) {
                public.push(*addr);
            }
        }
        // A failed lookup or one that only yields local addresses is what DNS-level blocking looks like.
        if public.is_empty() && host.parse::<IpAddr>().is_err() {
            let port = uri.port_u16().unwrap_or(if uri.scheme_str() == Some("http") { 80 } else { 443 });
            // ureq keeps at most 16 addresses per host.
            for ip in doh::lookup(host).into_iter().filter(|ip| is_public(*ip)).take(16) {
                public.push(SocketAddr::new(ip, port));
            }
        }
        if public.is_empty() {
            log::warn!("Refusing {host}: it does not resolve to a public address");
            return Err(system.err().unwrap_or(ureq::Error::HostNotFound));
        }
        Ok(public)
    }
}
