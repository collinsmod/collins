//! Removes Twitch's stitched-in ads from live media playlists before the HLS demuxer sees them.
//!
//! Twitch marks ad segments with a non-`live` title in `#EXTINF` (`Amazon|…`) and announces breaks with an
//! `#EXT-X-DATERANGE` of class `twitch-stitched-ad`. The demuxer numbers segments from `#EXT-X-MEDIA-SEQUENCE`
//! by position, so only ads at the start or the end of the window can go without renumbering what follows:
//! leading ones are dropped and the sequence moved past them, trailing ones are dropped as they are. A break
//! fills the whole window for its duration, so playback simply waits on the last picture until it ends.

/// Host of Twitch's live and VOD media playlists.
pub fn is_twitch_playlist(url: &str) -> bool {
    let rest = url.strip_prefix("https://").unwrap_or(url);
    let host = rest.split(['/', '?']).next().unwrap_or("");
    let path = rest[host.len()..].split('?').next().unwrap_or("");
    host.ends_with(".ttvnw.net") && path.ends_with(".m3u8")
}

struct Segment {
    /// Tag lines that belong to this segment, ending with its `#EXTINF`.
    lines: Vec<String>,
    uri: String,
    is_ad: bool,
}

pub fn strip_ads(playlist: &str) -> String {
    let mut header = Vec::new();
    let mut segments = Vec::new();
    let mut pending: Vec<String> = Vec::new();
    let mut pending_ad = false;
    let mut seen_segment = false;
    for line in playlist.lines() {
        let line = line.trim_end();
        if line.starts_with("#EXT-X-DATERANGE") && line.contains("twitch-stitched-ad") {
            continue;
        }
        if let Some(info) = line.strip_prefix("#EXTINF:") {
            let title = info.split_once(',').map_or("", |(_, t)| t.trim());
            pending_ad = !title.is_empty() && title != "live";
            pending.push(line.to_string());
            seen_segment = true;
            continue;
        }
        if line.starts_with('#') || line.is_empty() {
            if seen_segment {
                pending.push(line.to_string());
            } else {
                header.push(line.to_string());
            }
            continue;
        }
        segments.push(Segment { lines: std::mem::take(&mut pending), uri: line.to_string(), is_ad: pending_ad });
        pending_ad = false;
    }
    let leading = segments.iter().take_while(|s| s.is_ad).count();
    let trailing = segments[leading..].iter().rev().take_while(|s| s.is_ad).count();
    if leading == 0 && trailing == 0 {
        return playlist.to_string();
    }
    let kept = &segments[leading..segments.len() - trailing];
    let mut out = String::with_capacity(playlist.len());
    for line in &header {
        match line.strip_prefix("#EXT-X-MEDIA-SEQUENCE:").and_then(|n| n.trim().parse::<u64>().ok()) {
            Some(sequence) => out.push_str(&format!("#EXT-X-MEDIA-SEQUENCE:{}", sequence + leading as u64)),
            None => out.push_str(line),
        }
        out.push('\n');
    }
    for segment in kept {
        for line in &segment.lines {
            out.push_str(line);
            out.push('\n');
        }
        out.push_str(&segment.uri);
        out.push('\n');
    }
    // Tags after the last segment (ENDLIST, prefetch hints) stay; prefetch hints during a break point at ads.
    for line in pending.iter().filter(|l| !l.starts_with("#EXT-X-TWITCH-PREFETCH") || trailing == 0) {
        out.push_str(line);
        out.push('\n');
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    const ENDING_BREAK: &str = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:100\n\
        #EXT-X-DATERANGE:ID=\"stitched-ad-1\",CLASS=\"twitch-stitched-ad\",START-DATE=\"2026\"\n\
        #EXTINF:2.000,Amazon|123\nad1.ts\n#EXTINF:2.000,Amazon|123\nad2.ts\n\
        #EXT-X-PROGRAM-DATE-TIME:2026-12-09T10:00:00Z\n#EXTINF:2.000,live\nreal1.ts\n#EXTINF:2.000,live\nreal2.ts\n";

    #[test]
    fn leading_ads_go_and_the_sequence_moves_past_them() {
        let out = strip_ads(ENDING_BREAK);

        assert!(out.contains("#EXT-X-MEDIA-SEQUENCE:102"));
        assert!(!out.contains("ad1.ts") && !out.contains("ad2.ts") && !out.contains("stitched-ad"));
        assert!(out.contains("#EXT-X-PROGRAM-DATE-TIME:2026-12-09T10:00:00Z\n#EXTINF:2.000,live\nreal1.ts"));
    }

    #[test]
    fn trailing_ads_go_without_renumbering() {
        let playlist = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:7\n#EXTINF:2.0,live\nreal.ts\n#EXTINF:2.0,Amazon\nad.ts\n";

        let out = strip_ads(playlist);

        assert!(out.contains("#EXT-X-MEDIA-SEQUENCE:7") && out.contains("real.ts") && !out.contains("ad.ts"));
    }

    #[test]
    fn ads_between_real_segments_stay_so_numbering_holds() {
        let playlist = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:1\n#EXTINF:2,live\na.ts\n#EXTINF:2,Amazon\nb.ts\n#EXTINF:2,live\nc.ts\n";

        assert_eq!(strip_ads(playlist), playlist);
    }

    #[test]
    fn only_twitch_media_hosts_are_filtered() {
        assert!(is_twitch_playlist("https://video-weaver.fra05.hls.ttvnw.net/v1/playlist/abc.m3u8?x=1"));
        assert!(!is_twitch_playlist("https://video-edge-1.fra05.abs.hls.ttvnw.net/v1/segment/abc.ts"));
        assert!(!is_twitch_playlist("https://example.com/x.ttvnw.net/a.m3u8"));
    }
}
