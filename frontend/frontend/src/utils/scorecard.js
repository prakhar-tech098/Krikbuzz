export const MAX_WICKETS = 10;

export const round2 = (n) => Math.round((n + Number.EPSILON) * 100) / 100;

export const fmtOvers = (legalBalls) => `${Math.floor(legalBalls / 6)}.${legalBalls % 6}`;

/** 138.89 -> "138.89", 100 -> "100", 0 -> "0" */
export const fmtNumber = (value) => {
  const n = Number(value);
  return Number.isInteger(n) ? String(n) : n.toFixed(2);
};

export const teamCode = (name) => (name ? name.slice(0, 3).toUpperCase() : '');

/** 1 -> "1st", 2 -> "2nd", 3 -> "3rd", 4 -> "4th" */
export function ordinal(n) {
  const mod100 = n % 100;
  if (mod100 >= 11 && mod100 <= 13) return `${n}th`;
  return `${n}${['th', 'st', 'nd', 'rd'][n % 10] ?? 'th'}`;
}

export const inningsLabel = (n) => `${ordinal(n)} INNINGS`;

/** Mirrors the backend rules: all out, overs complete or target reached (declarations arrive via matchState). */
export function isInningsComplete(sc, wickets, legalBalls, totalRuns) {
  if (wickets >= MAX_WICKETS) return true;
  if (sc.oversPerInnings != null && legalBalls >= sc.oversPerInnings * 6) return true;
  if (sc.target != null && totalRuns >= sc.target) return true;
  return false;
}

export function dismissalText(type, bowler, fielder) {
  switch (type) {
    case 'BOWLED':
      return `b ${bowler}`;
    case 'CAUGHT':
      if (!fielder) return `caught b ${bowler}`;
      return fielder === bowler ? `c & b ${bowler}` : `c ${fielder} b ${bowler}`;
    case 'LBW':
      return `lbw b ${bowler}`;
    case 'STUMPED':
      return fielder ? `st ${fielder} b ${bowler}` : `stumped b ${bowler}`;
    case 'RUN_OUT':
      return fielder ? `run out (${fielder})` : 'run out';
    default:
      return 'out';
  }
}

const concededOffBowler = (ball) =>
  ball.runs + (ball.extraType === 'WIDE' || ball.extraType === 'NO_BALL' ? ball.extras : 0);

/**
 * Applies ONE delivery to the scorecard of its innings. Pure function (returns a new object).
 * `allBalls` is the live ball buffer; it is only used to detect maiden overs.
 */
export function applyBallToScorecard(sc, ball, allBalls) {
  const isWide = ball.extraType === 'WIDE';
  const legal = ball.legalDelivery;

  const totalRuns = sc.totalRuns + ball.runs + ball.extras;
  const legalBalls = sc.legalBalls + (legal ? 1 : 0);
  const wickets = sc.wickets + (ball.wicket ? 1 : 0);
  const complete = isInningsComplete(sc, wickets, legalBalls, totalRuns);

  // ----- extras -----
  const extrasBreakdown = { ...sc.extrasBreakdown, total: sc.extrasBreakdown.total + ball.extras };
  if (ball.extraType === 'WIDE') extrasBreakdown.wides += ball.extras;
  if (ball.extraType === 'NO_BALL') extrasBreakdown.noBalls += ball.extras;
  if (ball.extraType === 'BYE') extrasBreakdown.byes += ball.extras;
  if (ball.extraType === 'LEG_BYE') extrasBreakdown.legByes += ball.extras;

  // ----- strike rotation (same state machine as the simulator) -----
  const order = sc.batting.map((row) => row.name);
  let striker = sc.striker;
  let nonStriker = sc.nonStriker;
  const runsRun =
    ball.extraType === 'BYE' || ball.extraType === 'LEG_BYE'
      ? ball.runs + ball.extras
      : isWide || ball.extraType === 'NO_BALL'
        ? ball.runs + ball.extras - 1
        : ball.runs;

  if (ball.wicket) {
    if (wickets < MAX_WICKETS) striker = order[sc.wickets + 2]; // next batter in the order
  } else if (runsRun % 2 !== 0) {
    [striker, nonStriker] = [nonStriker, striker];
  }
  if (legal && legalBalls % 6 === 0) {
    [striker, nonStriker] = [nonStriker, striker];
  }

  // ----- batting -----
  const batting = sc.batting
    .map((row) => {
      if (row.name !== ball.batsman) return row;
      const runs = row.runs + ball.runs;
      const faced = row.balls + (isWide ? 0 : 1);
      let next = {
        ...row,
        runs,
        balls: faced,
        fours: row.fours + (ball.runs === 4 ? 1 : 0),
        sixes: row.sixes + (ball.runs === 6 ? 1 : 0),
        strikeRate: faced ? round2((runs * 100) / faced) : 0,
      };
      if (ball.wicket) {
        next = {
          ...next,
          isOut: true,
          status: 'OUT',
          dismissalType: ball.wicketType,
          bowler: ball.bowler,
          fielder: ball.fielder ?? null,
          dismissal: dismissalText(ball.wicketType, ball.bowler, ball.fielder),
          isDuck: runs === 0,
        };
      }
      return next;
    })
    .map((row) => {
      if (row.isOut) return { ...row, onStrike: false };
      const active = row.name === striker || row.name === nonStriker;
      if (!active) return { ...row, onStrike: false };
      return {
        ...row,
        status: complete ? 'NOT_OUT' : 'BATTING',
        dismissal: 'not out',
        onStrike: !complete && row.name === striker,
      };
    });

  // ----- bowling -----
  const index = sc.bowling.findIndex((row) => row.name === ball.bowler);
  const base =
    index >= 0
      ? sc.bowling[index]
      : { name: ball.bowler, overs: '0.0', legalBalls: 0, maidens: 0, runs: 0, wickets: 0, economy: 0, wides: 0, noBalls: 0 };

  const bowlerLegal = base.legalBalls + (legal ? 1 : 0);
  const bowlerRuns = base.runs + concededOffBowler(ball);
  let maidens = base.maidens;
  if (legal && ball.ball === 6) {
    const overBalls = allBalls.filter(
      (b) => b.innings === ball.innings && b.over === ball.over && b.bowler === ball.bowler,
    );
    const legalInOver = overBalls.filter((b) => b.legalDelivery).length;
    const concededInOver = overBalls.reduce((sum, b) => sum + concededOffBowler(b), 0);
    if (legalInOver === 6 && concededInOver === 0) maidens += 1;
  }

  const bowlerRow = {
    ...base,
    overs: fmtOvers(bowlerLegal),
    legalBalls: bowlerLegal,
    maidens,
    runs: bowlerRuns,
    wickets: base.wickets + (ball.wicket && ball.wicketType !== 'RUN_OUT' ? 1 : 0),
    economy: bowlerLegal ? round2((bowlerRuns * 6) / bowlerLegal) : 0,
    wides: base.wides + (isWide ? ball.extras : 0),
    noBalls: base.noBalls + (ball.extraType === 'NO_BALL' ? ball.extras : 0),
  };
  const bowling = index >= 0 ? sc.bowling.map((row, i) => (i === index ? bowlerRow : row)) : [...sc.bowling, bowlerRow];

  // ----- fall of wickets -----
  const fallOfWickets = ball.wicket
    ? [...sc.fallOfWickets, { wicket: wickets, runs: totalRuns, over: fmtOvers(legalBalls), batsman: ball.batsman }]
    : sc.fallOfWickets;

  const overs = fmtOvers(legalBalls);
  const inningsList = sc.inningsList.map((entry) =>
    entry.innings === sc.innings
      ? { ...entry, runs: totalRuns, wickets, overs, legalBalls, completed: entry.completed || complete }
      : entry,
  );

  return {
    ...sc,
    totalRuns,
    wickets,
    legalBalls,
    overs,
    runRate: legalBalls ? round2((totalRuns * 6) / legalBalls) : 0,
    extras: extrasBreakdown.total,
    extrasBreakdown,
    inningsComplete: complete,
    striker: complete ? null : striker,
    nonStriker: complete ? null : nonStriker,
    batting,
    bowling,
    fallOfWickets,
    inningsList,
    lastSeq: ball.seq,
  };
}