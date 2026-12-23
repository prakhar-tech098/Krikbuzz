import { useRef } from 'react';
import { ChevronLeft, ChevronRight } from 'lucide-react';

export default function FallOfWickets({ fallOfWickets }) {
  const scroller = useRef(null);
  const scrollBy = (delta) => scroller.current?.scrollBy({ left: delta, behavior: 'smooth' });

  return (
    <section className="card" aria-labelledby="fow-title">
      <h2 id="fow-title" className="mb-3 text-sm font-semibold text-white">Fall of wickets</h2>

      {fallOfWickets.length === 0 ? (
        <p className="text-sm text-slate-500">No wickets have fallen yet.</p>
      ) : (
        <div className="flex items-center gap-1">
          <button
            type="button"
            onClick={() => scrollBy(-220)}
            className="hidden shrink-0 rounded-lg p-1.5 text-slate-400 hover:bg-ink-800 hover:text-white focus-visible:outline-2 focus-visible:outline-live sm:block"
            aria-label="Scroll fall of wickets left"
          >
            <ChevronLeft size={20} aria-hidden="true" />
          </button>

          <ol
            ref={scroller}
            className="flex min-w-0 flex-1 snap-x gap-2 overflow-x-auto rounded-xl border border-ink-700 bg-ink-950/40 px-2 py-3 [scrollbar-width:thin]"
          >
            {fallOfWickets.map((fow) => (
              <li key={fow.wicket} className="w-24 shrink-0 snap-start text-center">
                <span className="inline-block rounded-full bg-red-500 px-2.5 py-0.5 text-xs font-bold tabular-nums text-white">
                  {fow.runs}/{fow.wicket}
                </span>
                <p className="mt-1.5 text-xs tabular-nums text-slate-400">{fow.over} ov</p>
                <p className="mt-0.5 text-sm font-medium leading-tight text-slate-100">{fow.batsman}</p>
              </li>
            ))}
          </ol>

          <button
            type="button"
            onClick={() => scrollBy(220)}
            className="hidden shrink-0 rounded-lg p-1.5 text-slate-400 hover:bg-ink-800 hover:text-white focus-visible:outline-2 focus-visible:outline-live sm:block"
            aria-label="Scroll fall of wickets right"
          >
            <ChevronRight size={20} aria-hidden="true" />
          </button>
        </div>
      )}
    </section>
  );
}