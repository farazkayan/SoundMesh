/** Two clocks: one runs slightly fast, then is brought back into line. */
export function ClockTicks() {
  const ticks = Array.from({ length: 25 }, (_, i) => i);
  return (
    <div className="clocks" data-enter="" aria-hidden="true">
      {['Host', 'This phone'].map((name, row) => (
        <div className="clock" key={name}>
          <span>{name}</span>
          <div className={row ? 'ticks drifting' : 'ticks'}>
            {ticks.map((i) => (
              <i key={i} style={{ left: `${(i / 24) * 100}%`, '--i': i } as React.CSSProperties} />
            ))}
          </div>
        </div>
      ))}
    </div>
  );
}
