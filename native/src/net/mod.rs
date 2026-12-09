//! Network access for the media engine. Nothing in libav opens connections; everything goes through here.

pub mod address;
pub mod client;
mod doh;
mod resolver;
pub mod stream;

pub use client::{FetchResponse, HttpClient, NetConfig, NetError, redact};
pub use stream::HttpStream;
