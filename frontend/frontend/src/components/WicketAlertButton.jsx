import { Bell, BellOff, BellRing, Loader2 } from 'lucide-react';
import { useWicketPush } from '../hooks/useWicketPush.js';

export default function WicketAlertButton({ matchId }) {
  const { available, subscribed, denied, busy, error, toggle } = useWicketPush(matchId);

  if (!available) return null;

  return (
    <button
      type="button"
      onClick={toggle}
      disabled={busy || denied}
      title={
        error ||
        (denied
          ? 'Notifications are blocked in your browser settings'
          : subscribed
            ? 'Turn off wicket push alerts'
            : 'Get push notifications when a wicket falls')
      }
      className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-semibold transition ${
        subscribed
          ? 'bg-live/15 text-live hover:bg-live/25'
          : 'bg-ink-700 text-slate-200 hover:bg-ink-600'
      } disabled:cursor-not-allowed disabled:opacity-50`}
    >
      {busy ? (
        <Loader2 size={13} className="animate-spin" aria-hidden="true" />
      ) : denied ? (
        <BellOff size={13} aria-hidden="true" />
      ) : subscribed ? (
        <BellRing size={13} aria-hidden="true" />
      ) : (
        <Bell size={13} aria-hidden="true" />
      )}
      {denied ? 'Alerts blocked' : subscribed ? 'Wicket alerts on' : 'Wicket alerts'}
    </button>
  );
}