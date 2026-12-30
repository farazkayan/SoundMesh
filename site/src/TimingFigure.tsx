import { useState } from 'react';

const TOTAL = 350;
const NETWORK = 30;

export function TimingFigure() {
  const [speaker, setSpeaker] = useState(120);
  const wait = TOTAL - NETWORK - speaker;
  const share = (ms: number) => ({ flexGrow: ms });

  return (
    <div className="timing" data-enter="">
      <p className="timing-answer" aria-live="polite">
        This phone hands the sound to its speaker <strong>{speaker} ms early</strong>.
      </p>
      <div className="timing-bar" aria-hidden="true">
        <span className="travel" style={share(NETWORK)} />
        <span className="wait" style={share(wait)} />
        <span className="speaker" style={share(speaker)} />
      </div>
      <div className="timing-ends" aria-hidden="true">
        <span>Captured on the host</span>
        <span>Heard, 350 ms later</span>
      </div>
      <ul className="timing-parts">
        <li><i className="travel" />Travels over Wi-Fi: {NETWORK} ms</li>
        <li><i className="wait" />Waits on this phone: {wait} ms</li>
        <li><i className="speaker" />Passes through the speaker: {speaker} ms</li>
      </ul>
      <label className="timing-control">
        <span>Speaker delay of this phone</span>
        <input
          type="range" min={20} max={240} step={10} value={speaker}
          aria-valuetext={`${speaker} milliseconds`}
          onChange={(event) => setSpeaker(Number(event.target.value))}
        />
      </label>
      <p className="note">Example values. Move the slider: the end never moves.</p>
    </div>
  );
}
