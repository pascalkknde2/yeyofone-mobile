import { invoke, isTauri } from "@tauri-apps/api/core";

/**
 * The macOS web view has no getDisplayMedia, so the desktop app captures the screen natively and
 * draws the frames on a canvas whose stream is published to the meeting.
 */
export const needsNativeShare = () =>
  isTauri() &&
  /Macintosh|Mac OS X/.test(navigator.userAgent) &&
  !navigator.mediaDevices?.getDisplayMedia;

export type NativeShare = { track: MediaStreamTrack; stop: () => void };

const FRAME_MS = 200;

/** Start capturing the main display. Throws when the permission is missing or capture fails. */
export async function startNativeShare(): Promise<NativeShare> {
  if (!(await invoke<boolean>("screen_capture_access", { prompt: true })))
    throw new Error("Screen recording is not allowed");
  const canvas = document.createElement("canvas");
  const context = canvas.getContext("2d");
  if (!context) throw new Error("No canvas");
  let stopped = false;
  let timer = 0;
  const draw = async () => {
    const raw = await invoke<ArrayBuffer | number[]>("screen_capture_frame");
    const bytes = raw instanceof ArrayBuffer ? raw : new Uint8Array(raw).buffer;
    const [width, height] = new Uint32Array(bytes.slice(0, 8));
    if (!width || !height) throw new Error("Empty frame");
    if (canvas.width !== width || canvas.height !== height) {
      canvas.width = width;
      canvas.height = height;
    }
    const pixels = new Uint8ClampedArray(bytes, 8, width * height * 4);
    context.putImageData(new ImageData(pixels, width, height), 0, 0);
  };
  await draw(); // fail now, not silently later
  const stream = canvas.captureStream(5);
  const track = stream.getVideoTracks()[0];
  const stop = () => {
    stopped = true;
    window.clearTimeout(timer);
    track.stop();
    track.dispatchEvent(new Event("ended"));
  };
  const loop = async () => {
    if (stopped) return;
    try {
      await draw();
    } catch {
      stop();
      return;
    }
    timer = window.setTimeout(() => void loop(), FRAME_MS);
  };
  timer = window.setTimeout(() => void loop(), FRAME_MS);
  return { track, stop };
}
