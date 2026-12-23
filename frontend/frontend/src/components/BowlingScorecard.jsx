import { fmtNumber } from '../utils/scorecard.js';

export default function BowlingScorecard({ bowling }) {
  return (
    <section className="card overflow-hidden p-0" aria-labelledby="bowling-title">
      <h2 id="bowling-title" className="sr-only">Bowling scorecard</h2>

      {bowling.length === 0 ? (
        <p className="p-4 text-sm text-slate-500">No deliveries bowled yet.</p>
      ) : (
        <div className="overflow-x-auto [scrollbar-width:thin]">
          <table className="w-full min-w-[460px] text-sm">
            <thead className="bg-ink-800/60 text-xs uppercase tracking-wider text-slate-400">
              <tr>
                <th scope="col" className="px-3 py-2.5 text-left font-semibold text-white">Bowling</th>
                <th scope="col" className="px-2 py-2.5 text-right font-semibold">O</th>
                <th scope="col" className="px-2 py-2.5 text-right font-semibold">M</th>
                <th scope="col" className="px-2 py-2.5 text-right font-semibold">R</th>
                <th scope="col" className="px-2 py-2.5 text-right font-semibold">W</th>
                <th scope="col" className="px-2 py-2.5 text-right font-semibold">Econ</th>
                <th scope="col" className="px-2 py-2.5 text-right font-semibold">Wd</th>
                <th scope="col" className="px-3 py-2.5 text-right font-semibold">Nb</th>
              </tr>
            </thead>
            <tbody>
              {bowling.map((row) => (
                <tr key={row.name} className="border-t border-ink-700">
                  <td className="px-3 py-2.5 font-semibold text-white">{row.name}</td>
                  <td className="px-2 py-2.5 text-right tabular-nums text-slate-300">{row.overs}</td>
                  <td className="px-2 py-2.5 text-right tabular-nums text-slate-300">{row.maidens}</td>
                  <td className="px-2 py-2.5 text-right tabular-nums text-slate-300">{row.runs}</td>
                  <td
                    className={`px-2 py-2.5 text-right tabular-nums ${
                      row.wickets > 0 ? 'font-bold text-red-400' : 'text-slate-300'
                    }`}
                  >
                    {row.wickets}
                  </td>
                  <td className="px-2 py-2.5 text-right tabular-nums text-slate-300">
                    {Number(row.economy).toFixed(2)}
                  </td>
                  <td className="px-2 py-2.5 text-right tabular-nums text-slate-400">{fmtNumber(row.wides)}</td>
                  <td className="px-3 py-2.5 text-right tabular-nums text-slate-400">{fmtNumber(row.noBalls)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}