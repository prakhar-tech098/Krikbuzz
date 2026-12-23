import { fmtNumber } from '../utils/scorecard.js';

export default function ExtrasSummary({ scorecard }) {
  const { extrasBreakdown: eb } = scorecard;

  return (
    <div className="border-t border-ink-600 text-sm">
      <div className="flex items-center justify-between gap-3 border-b border-ink-700 px-3 py-2.5">
        <span className="font-semibold">Extras</span>
        <span className="text-right text-slate-400">
          <span className="tabular-nums text-slate-200">{eb.total}</span> runs
          <span className="ml-1 tabular-nums">
            (wd {eb.wides}, nb {eb.noBalls}, b {eb.byes}, lb {eb.legByes})
          </span>
        </span>
      </div>
      <div className="flex items-center justify-between gap-3 px-3 py-2.5">
        <span className="font-semibold">Total</span>
        <span className="text-right">
          <span className="font-bold tabular-nums">
            {scorecard.totalRuns}/{scorecard.wickets}
          </span>{' '}
          <span className="tabular-nums text-slate-300">{scorecard.overs}</span>
          <span className="ml-1 text-slate-400">(RR: {fmtNumber(Number(scorecard.runRate).toFixed(2))})</span>
        </span>
      </div>
    </div>
  );
}