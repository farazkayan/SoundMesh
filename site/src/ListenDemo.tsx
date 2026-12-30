import { useEffect, useRef, useState } from 'react';
import { HITS, LOOP_SECONDS, PHONES, playBeat, type Beat } from './beat';

export function ListenDemo() {
  const [together, setTogether] = useState(false);
  const [status, setStatus] = useState<'stopped' | 'starting' | 'playing' | 'failed'>('stopped');
  const beat = useRef<Beat | null>(null);
  const wanted = useRef(false);
  const togetherRef = useRef(false);
  const lanes = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (status !== 'playing') return;
    let frame = 0;
    const hits = [...(lanes.current?.querySelectorAll<HTMLElement>('[data-at]') ?? [])];
    const follow = () => {
      const now = beat.current?.position() ?? 0;
      lanes.current?.style.setProperty('--now', String(now));
      // Light each hit as its own phone plays it, fading over 200 ms.
      for (const hit of hits) {
        const late = togetherRef.current ? 0 : Number(hit.dataset.delay);
        const since = (now * LOOP_SECONDS - Number(hit.dataset.at) - late + 2 * LOOP_SECONDS) % LOOP_SECONDS;
        hit.style.setProperty('--lit', String(Math.max(0, 1 - since / 0.2)));
      }
      frame = requestAnimationFrame(follow);
    };
    follow();
    return () => {
      cancelAnimationFrame(frame);
      for (const hit of hits) hit.style.removeProperty('--lit');
    };
  }, [status]);

  const stop = () => {
    wanted.current = false;
    beat.current?.stop();
    beat.current = null;
    setStatus('stopped');
  };
  useEffect(() => stop, []);

  const start = async () => {
    wanted.current = true;
    setStatus('starting');
    try {
      const started = await playBeat(together);
      if (!wanted.current) return started.stop();
      beat.current = started;
      setStatus('playing');
    } catch {
      if (wanted.current) setStatus('failed');
    }
  };

  const choose = (value: boolean) => {
    setTogether(value);
    togetherRef.current = value;
    beat.current?.setTogether(value);
  };

  const running = status === 'playing' || status === 'starting';
  return (
    <div className="listen">
      <div className={running ? 'lanes running' : 'lanes'} ref={lanes} aria-hidden="true">
        {PHONES.map((phone) => {
          const shift = together ? 0 : phone.delay / LOOP_SECONDS;
          return (
            <div className="lane" key={phone.name}>
              <span className="lane-name">{phone.name}</span>
              <div className="lane-track">
                <div className="hits" style={{ transform: `translateX(${shift * 100}%)` }}>
                  {[-1, 0].flatMap((turn) =>
                    HITS.map((hit) => (
                      <i
                        key={`${turn}-${hit.at}`}
                        data-at={hit.at}
                        data-delay={phone.delay}
                        style={{ left: `${(turn + hit.at / LOOP_SECONDS) * 100}%`, height: `${hit.size * 100}%` }}
                      />
                    )),
                  )}
                </div>
              </div>
            </div>
          );
        })}
        <div className="now-area"><div className="now" /></div>
      </div>

      <p className="listen-result" aria-live="polite">
        {together
          ? 'All four phones play each hit at the same moment.'
          : 'The slowest phone is 310 ms late, so every hit turns into an echo.'}
      </p>

      <div className="listen-controls">
        <button className="button" onClick={running ? stop : start}>
          {running ? 'Stop the beat' : 'Play the beat'}
        </button>
        <fieldset>
          <legend>When does each phone play?</legend>
          <label>
            <input type="radio" name="timing" checked={!together} onChange={() => choose(false)} />
            <span>When the sound arrives</span>
          </label>
          <label>
            <input type="radio" name="timing" checked={together} onChange={() => choose(true)} />
            <span>At a shared time</span>
          </label>
        </fieldset>
      </div>
      {status === 'failed' && (
        <p role="alert">Your browser did not start the sound. Check that this tab is allowed to play audio, then try again.</p>
      )}
      <p className="note">
        A simulation with example delays, made in your browser. It is not a recording of the app.
      </p>
    </div>
  );
}
