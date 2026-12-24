import { useEffect, useRef } from 'react';
import { inningsLabel, teamCode } from '../utils/scorecard.js';

export default function InningsSelector({ inningsList, current, liveInnings, onSelect }) {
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
        const live = inn.innings === liveInnings && !inn.completed;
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
            <span className="flex items-center gap-1.5 text-[11px] font-semibold uppercase tracking-wider text-slate-500">
              {inningsLabel(inn.innings)}
              {live && (
                <span className="inline-flex items-center gap-1 text-live">
                  <span className="h-1.5 w-1.5 animate-pulse rounded-full bg-live" aria-hidden="true" />
                  LIVE
                </span>
              )}
            </span>
            <span className="block text-sm font-semibold">
              <span title={inn.battingTeam}>{teamCode(inn.battingTeam)}</span>{' '}
              <span className="tabular-nums">
                {inn.runs}/{inn.wickets}
                {inn.declared ? 'd' : ''}
              </span>
            </span>
            <span className="block text-xs tabular-nums text-slate-400">{inn.overs} ov</span>
          </button>
        );
      })}
    </div>
  );
}