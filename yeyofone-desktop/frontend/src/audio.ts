/** Microphone capture for dictation and meetings: 16 kHz mono, which is what the speech model reads. */

export const SPEECH_RATE = 16_000;

/**
 * Turns audio into 16-bit samples at `outRate`, one chunk at a time. It only lowers the rate,
 * which is all a microphone needs: browsers capture at 22 kHz or more.
 */
export class Resampler {
  private position = 0;
  private carry = 0;
  private carried = 0;
  constructor(
    private readonly inRate: number,
    private readonly outRate = SPEECH_RATE,
  ) {}

  /** Averages the input samples that fall into each output sample (a simple low-pass). */
  push(input: Float32Array): Int16Array {
    const ratio = this.inRate / this.outRate;
    const out: number[] = [];
    let sum = this.carry;
    let count = this.carried;
    for (const sample of input) {
      sum += sample;
      count += 1;
      this.position += 1;
      if (this.position >= ratio) {
        this.position -= ratio;
        const mean = count ? sum / count : 0;
        out.push(Math.round(Math.max(-1, Math.min(1, mean)) * 32767));
        sum = 0;
        count = 0;
      }
    }
    this.carry = sum;
    this.carried = count;
    return Int16Array.from(out);
  }
}

/** A WAV file (16-bit mono) around the samples. */
export function encodeWav(
  chunks: Int16Array[],
  rate = SPEECH_RATE,
): Uint8Array<ArrayBuffer> {
  const samples = chunks.reduce((n, c) => n + c.length, 0);
  const bytes = new Uint8Array(44 + samples * 2);
  const view = new DataView(bytes.buffer);
  const text = (at: number, value: string) =>
    [...value].forEach((c, i) => view.setUint8(at + i, c.charCodeAt(0)));
  text(0, "RIFF");
  view.setUint32(4, 36 + samples * 2, true);
  text(8, "WAVE");
  text(12, "fmt ");
  view.setUint32(16, 16, true);
  view.setUint16(20, 1, true);
  view.setUint16(22, 1, true);
  view.setUint32(24, rate, true);
  view.setUint32(28, rate * 2, true);
  view.setUint16(32, 2, true);
  view.setUint16(34, 16, true);
  text(36, "data");
  view.setUint32(40, samples * 2, true);
  let at = 44;
  for (const chunk of chunks) {
    for (const sample of chunk) {
      view.setInt16(at, sample, true);
      at += 2;
    }
  }
  return bytes;
}

/** Root-mean-square loudness of a chunk, 0 to 1, for a level meter. */
export function level(chunk: Float32Array): number {
  if (chunk.length === 0) return 0;
  let sum = 0;
  for (const s of chunk) sum += s * s;
  return Math.min(1, Math.sqrt(sum / chunk.length) * 4);
}

export type RecordingResult = { wav: Uint8Array<ArrayBuffer>; seconds: number };

/** Records the microphone until stopped, or until `maxSeconds`. */
export class MicRecorder {
  private context: AudioContext | null = null;
  private stream: MediaStream | null = null;
  private node: ScriptProcessorNode | null = null;
  private source: MediaStreamAudioSourceNode | null = null;
  private chunks: Int16Array[] = [];
  private samples = 0;
  private resampler: Resampler | null = null;
  private stopped = false;

  constructor(
    private readonly onLevel: (level: number) => void,
    private readonly onLimit: () => void,
    private readonly maxSeconds: number,
  ) {}

  get seconds() {
    return this.samples / SPEECH_RATE;
  }

  async start() {
    this.stream = await navigator.mediaDevices.getUserMedia({
      audio: {
        channelCount: 1,
        echoCancellation: true,
        noiseSuppression: true,
      },
    });
    const context = new AudioContext();
    this.context = context;
    this.resampler = new Resampler(context.sampleRate);
    this.source = context.createMediaStreamSource(this.stream);
    this.node = context.createScriptProcessor(4096, 1, 1);
    this.node.onaudioprocess = (event) => {
      if (this.stopped) return;
      const input = event.inputBuffer.getChannelData(0);
      this.onLevel(level(input));
      const chunk = this.resampler!.push(input);
      this.chunks.push(chunk);
      this.samples += chunk.length;
      if (this.seconds >= this.maxSeconds) {
        this.stopped = true;
        this.onLimit();
      }
    };
    this.source.connect(this.node);
    // The processor only runs while connected onward; the output stays silent.
    this.node.connect(context.destination);
  }

  /** Stops and returns what was recorded; the microphone is released. */
  async stop(): Promise<RecordingResult> {
    this.stopped = true;
    this.node?.disconnect();
    this.source?.disconnect();
    this.stream?.getTracks().forEach((track) => track.stop());
    await this.context?.close().catch(() => undefined);
    this.node = this.source = this.stream = this.context = null;
    const chunks = this.chunks;
    this.chunks = [];
    return { wav: encodeWav(chunks), seconds: this.samples / SPEECH_RATE };
  }
}
