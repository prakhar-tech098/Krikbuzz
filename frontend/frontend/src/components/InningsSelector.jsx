import { useEffect, useRef } from 'react';
import { teamCode } from '../utils/scorecard.js';

export default function InningsSelector({ inningsList, current, onSelect }) {
  const activeRef = useRef(null);

  useEffect(() => {
    activeRef.current?.scrollIntoView({ inline: 'center', block: 'nearest', behavior: 'smooth' });
  }, [current]);

  if (!inningsList?.length) return null;

  return (
    <div
      role="tablist"
      aria-label="Innings"
      className="flex overflow-x-auto border-b border-ink-700 [scrollbar-width:thin]"
    >
      {inningsList.map((inn) => {
        const active = inn.innings === current;
        return (
          <button
            key={inn.innings}
            ref={active ? activeRef : null}
            type="button"
            role="tab"
            aria-selected={active}
            onClick={() => onSelect(inn.innings)}
            className={`shrink-0 border-b-2 px-4 py-3 text-left transition focus-visible:outline-2 focus-visible:outline-live ${
              active ? 'border-live text-live' : 'border-transparent text-slate-300 hover:text-white'
            }`}
          >
            <span className="block text-sm font-semibold tabular-nums">
              {teamCode(inn.battingTeam)} {inn.runs}/{inn.wickets} ({inn.overs})
            </span>
            <span className="block text-[11px] uppercase tracking-wider text-slate-500">
              Innings {inn.innings}
              {!inn.completed && ' · live'}
            </span>
          </button>
        );
      })}
    </div>
  );
}