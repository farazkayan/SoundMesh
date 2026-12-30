import { useRef } from 'react';
import { playRoomNote } from './roomNote';

/** Height is how far each phone stands out of the bottom edge. */
const ROOM = [
  { note: 'C', frequency: 261.63, height: 58, tilt: -7 },
  { note: 'D', frequency: 293.66, height: 82, tilt: 3 },
  { note: 'E', frequency: 329.63, height: 66, tilt: -3 },
  { note: 'G', frequency: 392.0, height: 96, tilt: 5 },
  { note: 'A', frequency: 440.0, height: 74, tilt: -5 },
  { note: 'high C', frequency: 523.25, height: 90, tilt: 2 },
  { note: 'high D', frequency: 587.33, height: 62, tilt: -4 },
  { note: 'high E', frequency: 659.25, height: 80, tilt: 7 },
];
const BARS = [22, 48, 82, 100, 76, 44, 20];

const REPO = 'https://github.com/farazkayan/SoundMesh';

export function Footer() {
  const room = useRef<HTMLDivElement>(null);

  const play = (index: number) => {
    // A browser that refuses sound still shows the phones responding.
    playRoomNote(ROOM[index].frequency).catch(() => {});
    const still = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    room.current?.querySelectorAll<HTMLElement>('.room-phone').forEach((phone, i) => {
      const lift = i === index ? -2.2 : -1;
      if (!still) {
        phone.querySelector('.room-body')?.animate(
          [{ translate: '0 0' }, { translate: `0 ${lift}rem`, offset: 0.18 }, { translate: '0 0' }],
          { duration: 700, easing: 'cubic-bezier(0.2, 0.8, 0.3, 1)' },
        );
        phone.querySelectorAll('.room-screen i').forEach((bar, k) =>
          bar.animate(
            [
              { scale: '1 1', backgroundColor: '#04211f' },
              { scale: `1 ${1.15 + ((k * 3 + i) % 4) * 0.22}`, backgroundColor: '#04211f', offset: 0.15 },
              { scale: '1 1' },
            ],
            { duration: 800, easing: 'ease-out' },
          ),
        );
      }
      phone.querySelector('.room-screen')?.animate(
        [{ backgroundColor: i === index ? '#fbfefd' : '#63d9d6' }, { backgroundColor: '#0d3431' }],
        { duration: 900, easing: 'ease-out' },
      );
    });
  };

  return (
    <footer>
      <div className="wrap footer-top">
        <div className="footer-play">
          <h2 id="room-title">Tap a phone. They all play.</h2>
          <p>Every phone in this row sounds the note at the same moment. Turn your volume up.</p>
        </div>
        <nav className="footer-links" aria-label="Footer">
          <ul>
            <li><a href="/">Home</a></li>
            <li><a href="/how-it-works/">How it works</a></li>
            <li><a href="/about/">About</a></li>
          </ul>
          <ul>
            <li><a href={`${REPO}/releases`}>All versions</a></li>
            <li><a href={REPO}>Source code</a></li>
            <li><a href={`${REPO}/issues`}>Report a problem</a></li>
            <li><a href={`${REPO}/blob/main/LICENSE`}>MIT licence</a></li>
          </ul>
        </nav>
      </div>

      <p className="wrap makers">
        Made by <a href="https://farazkh.dev">Faraz Kayan</a> and <a href="https://mahinite.xyz">Arifeen Mahin</a>
      </p>

      <div className="room" ref={room} role="group" aria-labelledby="room-title" data-enter="">
        {ROOM.map((phone, index) => (
          <button
            key={phone.note}
            type="button"
            className="room-phone"
            aria-label={`Play ${phone.note}`}
            style={{ '--stand': `${phone.height}%`, '--tilt': `${phone.tilt}deg`, '--i': index } as React.CSSProperties}
            onClick={() => play(index)}
          >
            <span className="room-body">
              <span className="room-screen">
                {BARS.map((height, k) => <i key={k} style={{ height: `${height * 0.42}%` }} />)}
              </span>
            </span>
          </button>
        ))}
      </div>
    </footer>
  );
}
