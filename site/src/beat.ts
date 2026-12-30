/** The demo's sound: a two-second loop, synthesised so no music is bundled. */

export const LOOP_SECONDS = 2;

/** Hits in seconds, with a height for drawing them. */
export const HITS: { at: number; size: number; kind: 'kick' | 'clap' | 'hat' | 'note'; pitch?: number }[] = [
  { at: 0, size: 1, kind: 'kick' },
  { at: 0.25, size: 0.35, kind: 'hat' },
  { at: 0.5, size: 0.8, kind: 'clap' },
  { at: 0.75, size: 0.5, kind: 'note', pitch: 440 },
  { at: 1, size: 1, kind: 'kick' },
  { at: 1.25, size: 0.55, kind: 'note', pitch: 523.25 },
  { at: 1.5, size: 0.8, kind: 'clap' },
  { at: 1.75, size: 0.5, kind: 'note', pitch: 659.25 },
];

/** Example delays: how long each phone would lag if it played on arrival. */
export const PHONES = [
  { name: 'Host', delay: 0, pan: -0.7 },
  { name: 'Phone 2', delay: 0.11, pan: 0.6 },
  { name: 'Phone 3', delay: 0.19, pan: -0.25 },
  { name: 'Phone 4', delay: 0.31, pan: 0.25 },
];

async function renderLoop(rate: number): Promise<AudioBuffer> {
  const context = new OfflineAudioContext(1, rate * LOOP_SECONDS, rate);
  const noise = context.createBuffer(1, rate * 0.2, rate);
  const samples = noise.getChannelData(0);
  for (let i = 0; i < samples.length; i++) samples[i] = Math.random() * 2 - 1;

  const envelope = (at: number, level: number, length: number) => {
    const gain = context.createGain();
    gain.gain.setValueAtTime(0.0001, at);
    gain.gain.exponentialRampToValueAtTime(level, at + 0.004);
    gain.gain.exponentialRampToValueAtTime(0.0001, at + length);
    gain.connect(context.destination);
    return gain;
  };
  const tone = (type: OscillatorType, at: number, from: number, to: number, level: number, length: number) => {
    const oscillator = context.createOscillator();
    oscillator.type = type;
    oscillator.frequency.setValueAtTime(from, at);
    oscillator.frequency.exponentialRampToValueAtTime(to, at + length * 0.6);
    oscillator.connect(envelope(at, level, length));
    oscillator.start(at);
    oscillator.stop(at + length);
  };
  const hiss = (at: number, frequency: number, level: number, length: number) => {
    const source = context.createBufferSource();
    source.buffer = noise;
    const filter = context.createBiquadFilter();
    filter.type = frequency > 5000 ? 'highpass' : 'bandpass';
    filter.frequency.value = frequency;
    source.connect(filter).connect(envelope(at, level, length));
    source.start(at);
  };

  for (const hit of HITS) {
    if (hit.kind === 'kick') tone('sine', hit.at, 150, 48, 0.9, 0.22);
    if (hit.kind === 'clap') hiss(hit.at, 1600, 0.9, 0.14);
    if (hit.kind === 'hat') hiss(hit.at, 8000, 0.25, 0.05);
    if (hit.kind === 'note') tone('triangle', hit.at, hit.pitch!, hit.pitch!, 0.45, 0.2);
  }
  return context.startRendering();
}

export interface Beat {
  setTogether(together: boolean): void;
  /** Position in the loop as 0–1. */
  position(): number;
  stop(): void;
}

export async function playBeat(together: boolean): Promise<Beat> {
  const context = new AudioContext();
  try {
    await context.resume();
    const source = context.createBufferSource();
    source.buffer = await renderLoop(context.sampleRate);
    source.loop = true;

    // Each phone has an on-time and a late path; switching fades between them.
    const late = context.createGain();
    const onTime = context.createGain();
    late.gain.value = together ? 0 : 1;
    onTime.gain.value = together ? 1 : 0;
    const master = context.createGain();
    master.gain.value = 0.32;
    master.connect(context.destination);
    late.connect(master);
    onTime.connect(master);

    for (const phone of PHONES) {
      const lateVoice = new DelayNode(context, { maxDelayTime: 1, delayTime: phone.delay });
      source.connect(lateVoice).connect(new StereoPannerNode(context, { pan: phone.pan })).connect(late);
      source.connect(new StereoPannerNode(context, { pan: phone.pan })).connect(onTime);
    }

    const startedAt = context.currentTime + 0.05;
    source.start(startedAt);
    return {
      setTogether(value) {
        late.gain.setTargetAtTime(value ? 0 : 1, context.currentTime, 0.02);
        onTime.gain.setTargetAtTime(value ? 1 : 0, context.currentTime, 0.02);
      },
      position: () => (Math.max(0, context.currentTime - startedAt) % LOOP_SECONDS) / LOOP_SECONDS,
      stop: () => void context.close(),
    };
  } catch (error) {
    void context.close();
    throw error;
  }
}
