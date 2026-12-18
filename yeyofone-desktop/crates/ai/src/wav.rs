//! Reads the PCM WAV files PJSIP records and turns them into 16 kHz mono samples for Whisper.

/// Whisper's input rate.
pub const WHISPER_RATE: u32 = 16_000;
/// Recordings longer than this are not transcribed (about 2 hours at 16 kHz).
pub const MAX_SECONDS: u32 = 2 * 60 * 60;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WavError {
    NotWav,
    Unsupported,
    TooLong,
}

impl std::fmt::Display for WavError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(match self {
            Self::NotWav => "The recording is not a WAV file.",
            Self::Unsupported => "The recording's audio format is not supported.",
            Self::TooLong => "The recording is too long to transcribe.",
        })
    }
}

impl std::error::Error for WavError {}

/// Mono audio in -1.0..=1.0 at `rate` samples per second.
#[derive(Debug, Clone, PartialEq)]
pub struct Pcm {
    pub rate: u32,
    pub samples: Vec<f32>,
}

impl Pcm {
    pub fn duration_ms(&self) -> u64 {
        (self.samples.len() as u64 * 1000)
            .checked_div(u64::from(self.rate))
            .unwrap_or(0)
    }
}

fn u16_at(bytes: &[u8], at: usize) -> Option<u16> {
    Some(u16::from_le_bytes(bytes.get(at..at + 2)?.try_into().ok()?))
}

fn u32_at(bytes: &[u8], at: usize) -> Option<u32> {
    Some(u32::from_le_bytes(bytes.get(at..at + 4)?.try_into().ok()?))
}

/// Parses a 16-bit PCM WAV (mono or stereo, any rate); stereo is mixed down to mono.
/// A truncated data chunk (a recording cut short) is read as far as it goes.
pub fn read_wav(bytes: &[u8]) -> Result<Pcm, WavError> {
    if bytes.get(0..4) != Some(b"RIFF") || bytes.get(8..12) != Some(b"WAVE") {
        return Err(WavError::NotWav);
    }
    let mut at = 12;
    let mut format: Option<(u16, u16, u32, u16)> = None;
    while at + 8 <= bytes.len() {
        let id = &bytes[at..at + 4];
        let size = u32_at(bytes, at + 4).ok_or(WavError::NotWav)? as usize;
        let body = at + 8;
        if id == b"fmt " {
            let tag = u16_at(bytes, body).ok_or(WavError::NotWav)?;
            let channels = u16_at(bytes, body + 2).ok_or(WavError::NotWav)?;
            let rate = u32_at(bytes, body + 4).ok_or(WavError::NotWav)?;
            let bits = u16_at(bytes, body + 14).ok_or(WavError::NotWav)?;
            format = Some((tag, channels, rate, bits));
        } else if id == b"data" {
            let (tag, channels, rate, bits) = format.ok_or(WavError::NotWav)?;
            // 1 = PCM; 0xFFFE = WAVE_FORMAT_EXTENSIBLE, which PJSIP doesn't write but is common.
            if !(tag == 1 || tag == 0xFFFE)
                || bits != 16
                || !(1..=2).contains(&channels)
                || rate == 0
            {
                return Err(WavError::Unsupported);
            }
            let end = body.saturating_add(size).min(bytes.len());
            let data = &bytes[body.min(end)..end];
            let frames = data.len() / (2 * channels as usize);
            if frames as u64 > u64::from(rate) * u64::from(MAX_SECONDS) {
                return Err(WavError::TooLong);
            }
            let mut samples = Vec::with_capacity(frames);
            for frame in data.chunks_exact(2 * channels as usize) {
                let mut sum = 0f32;
                for channel in frame.as_chunks::<2>().0 {
                    sum += f32::from(i16::from_le_bytes(*channel)) / 32768.0;
                }
                samples.push(sum / f32::from(channels));
            }
            return Ok(Pcm { rate, samples });
        }
        // Chunks are padded to an even size.
        at = body.saturating_add(size + (size & 1));
    }
    Err(WavError::NotWav)
}

/// Linear resampling to Whisper's 16 kHz; good enough for speech recognition.
pub fn to_whisper_rate(pcm: &Pcm) -> Vec<f32> {
    if pcm.rate == WHISPER_RATE || pcm.samples.is_empty() {
        return pcm.samples.clone();
    }
    let ratio = f64::from(pcm.rate) / f64::from(WHISPER_RATE);
    let count = (pcm.samples.len() as f64 / ratio).floor() as usize;
    (0..count)
        .map(|i| {
            let position = i as f64 * ratio;
            let index = position.floor() as usize;
            let fraction = (position - index as f64) as f32;
            let a = pcm.samples[index];
            let b = *pcm.samples.get(index + 1).unwrap_or(&a);
            a + (b - a) * fraction
        })
        .collect()
}

/// Root-mean-square level of the whole signal, to skip transcribing silent tracks.
pub fn rms(samples: &[f32]) -> f32 {
    if samples.is_empty() {
        return 0.0;
    }
    (samples.iter().map(|s| s * s).sum::<f32>() / samples.len() as f32).sqrt()
}

/// Length of the frames used to find where sound is, in milliseconds.
const FRAME_MS: usize = 20;
/// Quietest level (RMS) that counts as sound, whatever the track's loudness.
const FLOOR_RMS: f32 = 0.003;
/// A pause shorter than this does not split one stretch of speech in two.
const JOIN_GAP_FRAMES: usize = 15;
/// Sound shorter than this (a click, the tail of a word) is not speech.
const MIN_SPEECH_FRAMES: usize = 5;
/// How far past its own end a segment may be extended to take in the rest of a sentence.
const EXTEND_MS: u64 = 500;

/// How loud a 20 ms frame must be to count as sound in this track: a small share of its loud
/// parts (the 95th percentile of frame levels), and never below the noise floor.
pub fn sound_threshold(samples: &[f32]) -> f32 {
    let frame = WHISPER_RATE as usize * FRAME_MS / 1000;
    let mut levels: Vec<f32> = samples.chunks(frame).map(rms).collect();
    if levels.is_empty() {
        return FLOOR_RMS;
    }
    levels.sort_by(f32::total_cmp);
    let loud = levels[(levels.len() - 1) * 95 / 100];
    (loud * 0.1).max(FLOOR_RMS)
}

/// The stretches of a 16 kHz track where someone is speaking, as (start, end) in milliseconds.
pub fn speech_regions(samples: &[f32]) -> Vec<(u64, u64)> {
    let frame = WHISPER_RATE as usize * FRAME_MS / 1000;
    let threshold = sound_threshold(samples);
    let mut regions: Vec<(usize, usize)> = Vec::new();
    for (i, chunk) in samples.chunks(frame).enumerate() {
        if rms(chunk) < threshold {
            continue;
        }
        match regions.last_mut() {
            Some((_, end)) if i - *end <= JOIN_GAP_FRAMES => *end = i + 1,
            _ => regions.push((i, i + 1)),
        }
    }
    regions
        .into_iter()
        .filter(|(a, b)| b - a >= MIN_SPEECH_FRAMES)
        .map(|(a, b)| ((a * FRAME_MS) as u64, (b * FRAME_MS) as u64))
        .collect()
}

/// Corrects a segment's times against the track's speech. Whisper times a speaker's first line
/// from the start of the track when the track begins with silence, and its segment edges are
/// loose, so a caller who spoke at 0:05 would show up at 0:00. A segment takes the speech
/// stretches that lie mostly inside it (at least half of the shorter of the two), starts where
/// the first begins and ends where the last ends (by at most half a second past its own end). A
/// segment with no such stretch is kept as is.
pub fn snap_span(regions: &[(u64, u64)], start_ms: u64, end_ms: u64) -> (u64, u64) {
    let end_ms = end_ms.max(start_ms);
    let span = end_ms - start_ms;
    let mine: Vec<&(u64, u64)> = regions
        .iter()
        .filter(|(a, b)| {
            let overlap = (*b).min(end_ms).saturating_sub((*a).max(start_ms));
            overlap >= FRAME_MS as u64 * MIN_SPEECH_FRAMES as u64
                && overlap * 2 >= (b - a).min(span)
        })
        .collect();
    match (mine.first(), mine.last()) {
        (Some((first, _)), Some((_, last))) => {
            let start = (*first).max(start_ms);
            (start, (*last).min(end_ms + EXTEND_MS).max(start))
        }
        _ => (start_ms, end_ms),
    }
}

#[cfg(test)]
pub(crate) fn wav_bytes(rate: u32, channels: u16, samples: &[i16]) -> Vec<u8> {
    let data_len = (samples.len() * 2) as u32;
    let mut out = Vec::new();
    out.extend_from_slice(b"RIFF");
    out.extend_from_slice(&(36 + data_len).to_le_bytes());
    out.extend_from_slice(b"WAVEfmt ");
    out.extend_from_slice(&16u32.to_le_bytes());
    out.extend_from_slice(&1u16.to_le_bytes());
    out.extend_from_slice(&channels.to_le_bytes());
    out.extend_from_slice(&rate.to_le_bytes());
    out.extend_from_slice(&(rate * 2 * u32::from(channels)).to_le_bytes());
    out.extend_from_slice(&(2 * channels).to_le_bytes());
    out.extend_from_slice(&16u16.to_le_bytes());
    out.extend_from_slice(b"data");
    out.extend_from_slice(&data_len.to_le_bytes());
    for s in samples {
        out.extend_from_slice(&s.to_le_bytes());
    }
    out
}

#[cfg(test)]
mod snap_tests {
    use super::*;

    /// Silence with a burst of a tone from `from_ms` to `to_ms`, 16 kHz.
    fn burst(total_ms: usize, bursts: &[(usize, usize)]) -> Vec<f32> {
        (0..total_ms * 16)
            .map(|i| {
                if bursts.iter().any(|(a, b)| (a * 16..b * 16).contains(&i)) {
                    (i as f32 / 16_000.0 * 440.0 * std::f32::consts::TAU).sin() * 0.3
                } else {
                    0.0
                }
            })
            .collect()
    }

    fn near(actual: u64, expected: u64) -> bool {
        actual.abs_diff(expected) <= 40
    }

    #[test]
    fn speech_stretches_join_short_pauses_and_ignore_clicks() {
        // Two words 200 ms apart are one stretch; a 1 s gap splits; a 40 ms click is dropped.
        let mut samples = burst(12_000, &[(1_000, 2_000), (2_200, 3_000), (5_000, 6_000)]);
        for s in &mut samples[16 * 9_000..16 * 9_040] {
            *s = 0.5;
        }
        let regions = speech_regions(&samples);
        assert_eq!(regions.len(), 2, "{regions:?}");
        assert!(
            near(regions[0].0, 1_000) && near(regions[0].1, 3_000),
            "{regions:?}"
        );
        assert!(
            near(regions[1].0, 5_000) && near(regions[1].1, 6_000),
            "{regions:?}"
        );
        assert!(speech_regions(&[]).is_empty());
        assert!(speech_regions(&[0.0; 32_000]).is_empty());
    }

    #[test]
    fn a_late_speaker_is_timed_from_when_they_spoke() {
        let regions = speech_regions(&burst(15_000, &[(5_000, 8_000)]));
        let (start, end) = snap_span(&regions, 0, 9_000);
        assert!(near(start, 5_000) && near(end, 8_000), "{start} {end}");
    }

    #[test]
    fn the_tail_of_an_earlier_sentence_belongs_to_the_earlier_segment() {
        // Whisper cut the first sentence at 7.0 s, but the speaker went on to 7.4 s; the next
        // segment, which really starts at 11.5 s, was given the start 7.0 s.
        let regions = speech_regions(&burst(16_000, &[(4_400, 7_400), (11_500, 14_900)]));
        let (a, b) = snap_span(&regions, 4_420, 7_000);
        assert!(near(a, 4_420) && near(b, 7_400), "{a} {b}");
        let (a, b) = snap_span(&regions, 7_000, 15_000);
        assert!(near(a, 11_500) && near(b, 14_900), "{a} {b}");
    }

    #[test]
    fn a_segment_is_never_stretched_far_and_silent_ones_stay() {
        let regions = speech_regions(&burst(30_000, &[(5_000, 20_000)]));
        // The segment covers part of a long stretch: it keeps its own start, and may grow at the
        // end by half a second only.
        let (a, b) = snap_span(&regions, 6_000, 8_000);
        assert_eq!((a, b), (6_000, 8_500));
        assert_eq!(snap_span(&regions, 25_000, 27_000), (25_000, 27_000));
        assert_eq!(snap_span(&[], 0, 1_000), (0, 1_000));
        // A backwards segment stays well-formed.
        let (s, e) = snap_span(&regions, 9_000, 4_000);
        assert!(e >= s);
    }

    #[test]
    fn the_sound_threshold_follows_the_track_but_never_drops_below_the_floor() {
        assert_eq!(sound_threshold(&[0.0; 16_000]), FLOOR_RMS);
        assert!(sound_threshold(&burst(5_000, &[(0, 5_000)])) > FLOOR_RMS * 5.0);
        // Background hiss at a fifth of the speech level is not speech.
        let mut noisy = burst(10_000, &[(3_000, 6_000)]);
        for (i, s) in noisy.iter_mut().enumerate() {
            if !(3_000 * 16..6_000 * 16).contains(&i) {
                *s = if i % 2 == 0 { 0.02 } else { -0.02 };
            }
        }
        let regions = speech_regions(&noisy);
        assert_eq!(regions.len(), 1, "{regions:?}");
        assert!(near(regions[0].0, 3_000), "{regions:?}");
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_mono_pcm() {
        let pcm = read_wav(&wav_bytes(8000, 1, &[0, 16384, -16384, 32767])).unwrap();
        assert_eq!(pcm.rate, 8000);
        assert_eq!(pcm.samples, vec![0.0, 0.5, -0.5, 32767.0 / 32768.0]);
        assert_eq!(pcm.duration_ms(), 0);
    }

    #[test]
    fn mixes_stereo_to_mono() {
        let pcm = read_wav(&wav_bytes(16000, 2, &[16384, 0, -16384, -16384])).unwrap();
        assert_eq!(pcm.samples, vec![0.25, -0.5]);
    }

    #[test]
    fn rejects_other_files_and_formats() {
        assert_eq!(read_wav(b"not audio at all"), Err(WavError::NotWav));
        let mut eight_bit = wav_bytes(8000, 1, &[0, 0]);
        eight_bit[34] = 8;
        assert_eq!(read_wav(&eight_bit), Err(WavError::Unsupported));
    }

    #[test]
    fn reads_a_truncated_recording() {
        let mut bytes = wav_bytes(8000, 1, &[100, 200, 300, 400]);
        bytes.truncate(bytes.len() - 3);
        assert_eq!(read_wav(&bytes).unwrap().samples.len(), 2);
    }

    #[test]
    fn resamples_to_16k() {
        let pcm = Pcm {
            rate: 8000,
            samples: vec![0.0, 1.0, 0.0, 1.0],
        };
        assert_eq!(
            to_whisper_rate(&pcm),
            vec![0.0, 0.5, 1.0, 0.5, 0.0, 0.5, 1.0, 1.0]
        );
        let same = Pcm {
            rate: 16_000,
            samples: vec![0.25; 3],
        };
        assert_eq!(to_whisper_rate(&same), vec![0.25; 3]);
        let down = Pcm {
            rate: 48_000,
            samples: (0..48).map(|i| i as f32).collect(),
        };
        assert_eq!(to_whisper_rate(&down).len(), 16);
    }

    #[test]
    fn rms_of_signal() {
        assert_eq!(rms(&[]), 0.0);
        assert!((rms(&[0.5, -0.5]) - 0.5).abs() < 1e-6);
    }
}
