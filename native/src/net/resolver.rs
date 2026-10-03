//! DNS resolution that only ever yields public addresses.
//!
//! ureq connects to exactly the addresses a resolver returns, so filtering here closes the DNS-rebinding gap:
//! there is no second lookup between the check and the connection. Redirects go through the same resolver.

use std::fmt;

use ureq::config::Config;
use ureq::http::Uri;
use ureq::unversioned::resolver::{DefaultResolver, ResolvedSocketAddrs, Resolver};
use ureq::unversioned::transport::NextTimeout;

use super::address::is_public;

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
        let resolved = self.inner.resolve(uri, config, timeout)?;
        let host = uri.host().unwrap_or_default();
        if self.allow_private || self.proxy_host.as_deref() == Some(host) {
            return Ok(resolved);
        }
        let mut public = self.inner.empty();
        public.truncate(0);
        for addr in resolved.iter() {
            if is_public(addr.ip()) {
                public.push(*addr);
            }
        }
        if public.is_empty() {
            log::warn!("Refusing {host}: it resolves only to non-public addresses");
            return Err(ureq::Error::HostNotFound);
        }
        Ok(public)
    }
}
