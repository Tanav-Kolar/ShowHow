// Records microphone audio as short clips, for Sarvam to transcribe. Each clip is a complete file, which is why
// Teach mode starts a new recorder at every tap instead of slicing one long recording.
export const canRecord = !!(navigator.mediaDevices?.getUserMedia && window.MediaRecorder);
let stream = null;

export async function openMic() {
  stream ??= await navigator.mediaDevices.getUserMedia({ audio: true });
  return stream;
}

export function closeMic() {
  stream?.getTracks().forEach(track => track.stop());
  stream = null;
}

// Starts recording now. stop() ends the clip and resolves to its Blob.
export async function startClip() {
  const rec = new MediaRecorder(await openMic());
  const parts = [];
  rec.ondataavailable = e => { if (e.data.size) parts.push(e.data); };
  const done = new Promise(resolve => { rec.onstop = () => resolve(new Blob(parts, { type: rec.mimeType || 'audio/webm' })); });
  rec.start();
  return { stop() { if (rec.state !== 'inactive') rec.stop(); return done; } };
}
