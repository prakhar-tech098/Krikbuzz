import { fmtNumber } from '../utils/scorecard.js';
import ExtrasSummary from './ExtrasSummary.jsx';

function Badge({ label, title, className }) {
  return (
    <span
      title={title}
      aria-label={title}
      className={`inline-grid h-[18px] min-w-[18px] place-items-center rounded-full px-1 text-[10px] font-bold leading-none ${className}`}
    >
      {label}
    </span>
  );
}

function BatterRow({ row, inningsComplete }) {
  const yetToBat = row.status === 'YET_TO_BAT';
  const notOut = row.status === 'BATTING' || row.status === 'NOT_OUT';
  const batting = row.status === 'BATTING';

  return (
    <tr
      className={`border-t border-ink-700 align-top ${
        batting ? 'bg-live/10 shadow-[inset_3px_0_0_var(--color-live)]' : ''
      } ${yetToBat ? 'text-slate-500' : ''}`}
    >
      <td className="px-3 py-2.5">
        <div className="flex flex-wrap items-center gap-1.5">
          <span className={`font-semibold ${yetToBat ? 'text-slate-400' : 'text-white'}`}>
            {row.name}
            {row.onStrike && <span className="ml-0.5 text-live" title="On strike">*</span>}
          </span>
          {row.wicketKeeper && <Badge label="Wk" title="Wicketkeeper" className="bg-gold text-ink-950" />}
          {row.captain && <Badge label="C" title="Captain" className="bg-red-500 text-white" />}
          {row.isDuck && (
            <span title="Out for a duck" role="img" aria-label="Duck" className="text-xs">
              🦆
            </span>
          )}
        </div>

        {notOut ? (
          <span className="mt-1 inline-block rounded-full bg-live/90 px-2 py-0.5 text-[10px] font-extrabold tracking-wide text-ink-950">
            NOT OUT
          </span>
        ) : (
          <p className="mt-0.5 text-xs text-slate-400">
            {yetToBat ? (inningsComplete ? 'did not bat' : 'yet to bat') : row.dismissal}
          </p>
        )}
      </td>

      <td className={`px-2 py-2.5 text-right tabular-nums ${yetToBat ? '' : 'font-semibold text-white'}`}>
        {yetToBat ? '–' : row.runs}
      </td>
      <td className="px-2 py-2.5 text-right tabular-nums text-slate-300">{yetToBat ? '–' : row.balls}</td>
      <td className={`px-2 py-2.5 text-right tabular-nums ${row.fours > 0 ? 'font-semibold text-live' : 'text-slate-400'}`}>
        {yetToBat ? '–' : row.fours}
      </td>
      <td className={`px-2 py-2.5 text-right tabular-nums ${row.sixes > 0 ? 'font-semibold text-live' : 'text-slate-400'}`}>
        {yetToBat ? '–' : row.sixes}
      </td>
      <td className="px-3 py-2.5 text-right tabular-nums text-slate-300">
        {yetToBat || row.balls === 0 ? '–' : fmtNumber(row.strikeRate)}
      </td>
    </tr>
  );
}

export default function BattingScorecard({ scorecard }) {
  return (
    <section className="card overflow-hidden p-0" aria-labelledby="batting-title">
      <h2 id="batting-title" className="sr-only">Batting scorecard</h2>

      <div className="overflow-x-auto [scrollbar-width:thin]">
        <table className="w-full min-w-[480px] text-sm">
          <thead className="bg-ink-800/60 text-xs uppercase tracking-wider text-slate-400">
            <tr>
              <th scope="col" className="px-3 py-2.5 text-left font-semibold text-white">Batsman</th>
              <th scope="col" className="px-2 py-2.5 text-right font-semibold">R</th>
              <th scope="col" className="px-2 py-2.5 text-right font-semibold">B</th>
              <th scope="col" className="px-2 py-2.5 text-right font-semibold">4s</th>
              <th scope="col" className="px-2 py-2.5 text-right font-semibold">6s</th>
              <th scope="col" className="px-3 py-2.5 text-right font-semibold">SR</th>
            </tr>
          </thead>
          <tbody>
            {scorecard.batting.map((row) => (
              <BatterRow key={row.name} row={row} inningsComplete={scorecard.inningsComplete} />
            ))}
          </tbody>
        </table>
      </div>

      <ExtrasSummary scorecard={scorecard} />
    </section>
  );
}