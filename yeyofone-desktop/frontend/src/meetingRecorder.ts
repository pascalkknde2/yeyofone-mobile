import { invoke } from "@tauri-apps/api/core";

/** A recording of the meeting as this computer sees and hears it, written to a file as it goes. */
export type MeetingRecorder = {
  /** Mix another person's (or your own) audio into the recording. */
  addAudio: (track: MediaStreamTrack) => void;
  /** Stop, finish the file and return where it was saved. */
  stop: () => Promise<string>;
};

const WIDTH = 1280;
const HEIGHT = 720;
const FPS = 15;

const MIME_TYPES: [string, string][] = [
  ["video/mp4;codecs=avc1.42E01E,mp4a.40.2", "mp4"],
  ["video/mp4", "mp4"],
  ["video/webm;codecs=vp8,opus", "webm"],
  ["video/webm", "webm"],
];

/** The first format this web view can record, with its file extension. */
function pickFormat(): { mime: string; ext: string } | null {
  if (typeof MediaRecorder === "undefined") return null;
  for (const [mime, ext] of MIME_TYPES)
    if (MediaRecorder.isTypeSupported(mime)) return { mime, ext };
  return null;
}

/**
 * Record the stage: the picture is whatever the stage video shows, the sound is everyone's audio
 * mixed. Throws when this web view cannot record or the file cannot be created.
 */
export async function startRecorder(options: {
  name: string;
  stageVideo: () => HTMLVideoElement | null;
  stageLabel: () => string;
  audio: MediaStreamTrack[];
}): Promise<MeetingRecorder> {
  const format = pickFormat();
  if (!format) throw new Error("This computer cannot record video");
  const canvas = document.createElement("canvas");
  canvas.width = WIDTH;
  canvas.height = HEIGHT;
  const context = canvas.getContext("2d");
  if (!context) throw new Error("No canvas");

  const sound = new AudioContext();
  const mix = sound.createMediaStreamDestination();
  const added = new Set<string>();
  const addAudio = (track: MediaStreamTrack) => {
    if (track.kind !== "audio" || added.has(track.id)) return;
    added.add(track.id);
    sound.createMediaStreamSource(new MediaStream([track])).connect(mix);
  };
  options.audio.forEach(addAudio);

  const draw = () => {
    context.fillStyle = "#10285a";
    context.fillRect(0, 0, WIDTH, HEIGHT);
    const video = options.stageVideo();
    if (video && video.videoWidth > 0 && video.videoHeight > 0) {
      const scale = Math.min(WIDTH / video.videoWidth, HEIGHT / video.videoHeight);
      const w = video.videoWidth * scale;
      const h = video.videoHeight * scale;
      context.drawImage(video, (WIDTH - w) / 2, (HEIGHT - h) / 2, w, h);
    }
    const label = options.stageLabel();
    if (label) {
      context.font = "600 26px system-ui, sans-serif";
      const width = context.measureText(label).width + 28;
      context.fillStyle = "#000000a0";
      context.fillRect(24, HEIGHT - 70, width, 46);
      context.fillStyle = "#fff";
      context.fillText(label, 38, HEIGHT - 38);
    }
  };
  draw();
  const picture = setInterval(draw, 1000 / FPS);

  const stream = new MediaStream([
    ...canvas.captureStream(FPS).getVideoTracks(),
    ...mix.stream.getAudioTracks(),
  ]);
  const recorder = new MediaRecorder(stream, { mimeType: format.mime });
  const cleanup = () => {
    clearInterval(picture);
    stream.getTracks().forEach((track) => track.stop());
    void sound.close().catch(() => {});
  };

  let path: string;
  try {
    path = await invoke<string>("meeting_recording_open", {
      name: options.name,
      ext: format.ext,
    });
  } catch (reason) {
    cleanup();
    throw reason;
  }

  // Chunks are written one after another, in order.
  let writing: Promise<unknown> = Promise.resolve();
  let failed: unknown = null;
  recorder.ondataavailable = (event) => {
    if (event.data.size === 0) return;
    writing = writing
      .then(async () => {
        const bytes = new Uint8Array(await event.data.arrayBuffer());
        await invoke("meeting_recording_chunk", bytes);
      })
      .catch((reason) => {
        failed = reason;
      });
  };
  recorder.start(2000);

  return {
    addAudio,
    stop: async () => {
      if (recorder.state !== "inactive") {
        await new Promise<void>((resolve) => {
          recorder.onstop = () => resolve();
          recorder.stop();
        });
      }
      cleanup();
      await writing;
      const saved = await invoke<string>("meeting_recording_close");
      if (failed) throw failed;
      return saved || path;
    },
  };
}
