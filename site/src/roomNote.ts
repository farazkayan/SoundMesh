/** One pluck, played by several voices at the same instant like phones in a room. */

let context: AudioContext | null = null;

export async function playRoomNote(frequency: number) {
  context ??= new AudioContext();
  await context.resume();
  const at = context.currentTime + 0.02;
  for (const [pan, detune] of [[-0.8, -4], [-0.25, 3], [0.25, -2], [0.8, 5]]) {
    const oscillator = new OscillatorNode(context, { type: 'triangle', frequency, detune });
    const gain = new GainNode(context, { gain: 0 });
    gain.gain.setValueAtTime(0.0001, at);
    gain.gain.exponentialRampToValueAtTime(0.09, at + 0.008);
    gain.gain.exponentialRampToValueAtTime(0.0001, at + 0.9);
    oscillator.connect(gain).connect(new StereoPannerNode(context, { pan })).connect(context.destination);
    oscillator.start(at);
    oscillator.stop(at + 0.95);
  }
}
