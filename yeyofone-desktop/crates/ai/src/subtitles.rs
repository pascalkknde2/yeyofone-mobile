//! Subtitle and text files made from a transcript: SubRip (.srt), WebVTT (.vtt) and plain text.

use crate::transcript::{Segment, Speaker};

/// Longest line a viewer reads comfortably, and lines per cue.
const MAX_LINE: usize = 42;
const MAX_LINES: usize = 2;
/// A cue is never shown for less than this, unless the next one starts sooner.
const MIN_CUE_MS: u64 = 700;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Format {
    Srt,
    Vtt,
    Text,
}

impl Format {
    pub fn parse(name: &str) -> Option<Self> {
        match name {
            "srt" => Some(Self::Srt),
            "vtt" => Some(Self::Vtt),
            "txt" => Some(Self::Text),
            _ => None,
        }
    }

    pub fn extension(self) -> &'static str {
        match self {
            Self::Srt => "srt",
            Self::Vtt => "vtt",
            Self::Text => "txt",
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
struct Cue {
    start_ms: u64,
    end_ms: u64,
    lines: Vec<String>,
}

/// Wraps text into lines of at most `MAX_LINE` characters, breaking between words.
fn wrap(text: &str) -> Vec<String> {
    let mut lines = Vec::new();
    let mut line = String::new();
    for word in text.split_whitespace() {
        let word: String = word.chars().take(MAX_LINE).collect();
        let joined = line.chars().count() + 1 + word.chars().count();
        if !line.is_empty() && joined > MAX_LINE {
            lines.push(std::mem::take(&mut line));
        }
        if !line.is_empty() {
            line.push(' ');
        }
        line.push_str(&word);
    }
    if !line.is_empty() {
        lines.push(line);
    }
    lines
}

/// Splits one segment into cues of at most two lines, sharing its time by length of text.
fn cues_of(segment: &Segment, speakers: bool) -> Vec<Cue> {
    let prefix = match (speakers, segment.speaker) {
        (true, Speaker::You) => "You: ",
        (true, Speaker::Them) => "Caller: ",
        _ => "",
    };
    let lines = wrap(&format!("{prefix}{}", segment.text));
    if lines.is_empty() {
        return Vec::new();
    }
    let groups: Vec<Vec<String>> = lines.chunks(MAX_LINES).map(<[String]>::to_vec).collect();
    let total: usize = groups
        .iter()
        .map(|g| g.iter().map(|l| l.chars().count()).sum::<usize>())
        .sum();
    let span = segment.end_ms.saturating_sub(segment.start_ms);
    let mut start = segment.start_ms;
    let mut used = 0usize;
    groups
        .into_iter()
        .map(|lines| {
            used += lines.iter().map(|l| l.chars().count()).sum::<usize>();
            let end = segment.start_ms + span * used as u64 / total.max(1) as u64;
            let cue = Cue {
                start_ms: start,
                end_ms: end,
                lines,
            };
            start = end;
            cue
        })
        .collect()
}

/// All cues in time order: never overlapping, each shown at least a moment where there's room.
fn cues(segments: &[Segment], speakers: bool) -> Vec<Cue> {
    let mut all: Vec<Cue> = segments.iter().flat_map(|s| cues_of(s, speakers)).collect();
    all.sort_by_key(|c| (c.start_ms, c.end_ms));
    for i in 0..all.len() {
        let next_start = all.get(i + 1).map(|n| n.start_ms);
        let cue = &mut all[i];
        cue.end_ms = cue.end_ms.max(cue.start_ms + MIN_CUE_MS);
        if let Some(next) = next_start {
            cue.end_ms = cue.end_ms.min(next).max(cue.start_ms);
        }
    }
    all.retain(|c| c.end_ms > c.start_ms);
    all
}

fn clock(ms: u64, separator: char) -> String {
    format!(
        "{:02}:{:02}:{:02}{separator}{:03}",
        ms / 3_600_000,
        ms / 60_000 % 60,
        ms / 1000 % 60,
        ms % 1000
    )
}

/// The file's contents. `speakers` puts "You:" / "Caller:" before what each side said.
pub fn render(segments: &[Segment], format: Format, speakers: bool) -> String {
    match format {
        Format::Srt => cues(segments, speakers)
            .iter()
            .enumerate()
            .map(|(i, c)| {
                format!(
                    "{}\n{} --> {}\n{}\n",
                    i + 1,
                    clock(c.start_ms, ','),
                    clock(c.end_ms, ','),
                    c.lines.join("\n")
                )
            })
            .collect::<Vec<_>>()
            .join("\n"),
        Format::Vtt => {
            let body = cues(segments, speakers)
                .iter()
                .map(|c| {
                    format!(
                        "{} --> {}\n{}\n",
                        clock(c.start_ms, '.'),
                        clock(c.end_ms, '.'),
                        // "-->" and "&" or "<" would be read as markup in WebVTT.
                        c.lines
                            .join("\n")
                            .replace('&', "&amp;")
                            .replace('<', "&lt;")
                            .replace("-->", "--&gt;")
                    )
                })
                .collect::<Vec<_>>()
                .join("\n");
            format!("WEBVTT\n\n{body}")
        }
        Format::Text => {
            let mut out = String::new();
            for s in segments {
                if !out.is_empty() {
                    out.push('\n');
                }
                match (speakers, s.speaker) {
                    (true, Speaker::You) => out.push_str("You: "),
                    (true, Speaker::Them) => out.push_str("Caller: "),
                    _ => {}
                }
                out.push_str(&s.text);
            }
            out.push('\n');
            out
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn seg(speaker: Speaker, start_ms: u64, end_ms: u64, text: &str) -> Segment {
        Segment {
            speaker,
            start_ms,
            end_ms,
            text: text.into(),
        }
    }

    #[test]
    fn srt_numbers_cues_and_uses_commas() {
        let srt = render(
            &[
                seg(Speaker::Unknown, 0, 2_500, "Hello there."),
                seg(
                    Speaker::Unknown,
                    3_600_000 + 61_005,
                    3_600_000 + 63_000,
                    "Later.",
                ),
            ],
            Format::Srt,
            false,
        );
        assert_eq!(
            srt,
            "1\n00:00:00,000 --> 00:00:02,500\nHello there.\n\n\
             2\n01:01:01,005 --> 01:01:03,000\nLater.\n"
        );
    }

    #[test]
    fn vtt_has_a_header_dots_and_escapes_markup() {
        let vtt = render(
            &[seg(Speaker::Unknown, 1_000, 2_000, "a < b & c --> d")],
            Format::Vtt,
            false,
        );
        assert_eq!(
            vtt,
            "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\na &lt; b &amp; c --&gt; d\n"
        );
    }

    #[test]
    fn long_text_is_wrapped_and_split_into_cues_sharing_the_time() {
        let text = "one two three four five six seven eight nine ten eleven twelve \
                    thirteen fourteen fifteen sixteen seventeen eighteen nineteen twenty";
        let parts = cues_of(&seg(Speaker::Unknown, 0, 8_000, text), false);
        assert!(parts.len() >= 2, "{parts:?}");
        for cue in &parts {
            assert!(cue.lines.len() <= MAX_LINES);
            assert!(cue.lines.iter().all(|l| l.chars().count() <= MAX_LINE));
        }
        assert_eq!(parts[0].start_ms, 0);
        assert_eq!(parts.last().unwrap().end_ms, 8_000);
        assert!(parts.windows(2).all(|w| w[0].end_ms == w[1].start_ms));
        let words: Vec<_> = parts
            .iter()
            .flat_map(|c| {
                c.lines
                    .join(" ")
                    .split(' ')
                    .map(String::from)
                    .collect::<Vec<_>>()
            })
            .collect();
        assert_eq!(words.join(" "), text);
    }

    #[test]
    fn cues_never_overlap_and_are_shown_long_enough_when_there_is_room() {
        let out = cues(
            &[
                seg(Speaker::You, 0, 100, "Hi."),
                seg(Speaker::Them, 5_000, 5_050, "Hello."),
                seg(Speaker::You, 5_300, 6_000, "Right."),
            ],
            false,
        );
        assert_eq!(out[0].end_ms, MIN_CUE_MS);
        // The second would run to 5_750, but the third starts at 5_300.
        assert_eq!(out[1].end_ms, 5_300);
        assert!(out.windows(2).all(|w| w[0].end_ms <= w[1].start_ms));
    }

    #[test]
    fn speakers_are_named_only_when_asked() {
        let segments = [
            seg(Speaker::You, 0, 1_000, "Hi."),
            seg(Speaker::Them, 1_000, 2_000, "Hello."),
        ];
        assert_eq!(render(&segments, Format::Text, false), "Hi.\nHello.\n");
        assert_eq!(
            render(&segments, Format::Text, true),
            "You: Hi.\nCaller: Hello.\n"
        );
        assert!(render(&segments, Format::Srt, true).contains("Caller: Hello."));
    }

    #[test]
    fn nothing_to_say_gives_empty_files() {
        assert_eq!(render(&[], Format::Srt, false), "");
        assert_eq!(render(&[], Format::Vtt, false), "WEBVTT\n\n");
        assert_eq!(render(&[], Format::Text, false), "\n");
        assert_eq!(Format::parse("srt"), Some(Format::Srt));
        assert_eq!(Format::parse("exe"), None);
        assert_eq!(Format::Vtt.extension(), "vtt");
    }
}
