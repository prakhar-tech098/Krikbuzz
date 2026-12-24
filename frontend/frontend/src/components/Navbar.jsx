import { Link, useLocation } from 'react-router-dom';
import { LogOut, Radio, ShieldCheck } from 'lucide-react';
import { useAuth } from '../context/AuthContext.jsx';

export default function Navbar() {
  const { user, logout } = useAuth();
  const { pathname } = useLocation();
  const isAdmin = user?.role === 'ADMIN';
  const onAdminPage = pathname.startsWith('/admin');

  return (
    <header className="sticky top-0 z-30 border-b border-ink-700 bg-ink-950/85 backdrop-blur">
      <div className="mx-auto flex max-w-7xl items-center justify-between gap-3 px-4 py-3">
        <Link to="/" className="flex items-center gap-2 focus-visible:outline-2 focus-visible:outline-live" aria-label="Krikbuzz Live home">
          <span className="grid h-9 w-9 place-items-center rounded-xl bg-live/15 text-live">
            <Radio size={20} aria-hidden="true" />
          </span>
          <span className="text-lg font-bold tracking-tight">
            Krikbuzz<span className="text-live"> Live</span>
          </span>
        </Link>

        <div className="flex items-center gap-3">
          {isAdmin && (
            <Link
              to={onAdminPage ? '/' : '/admin'}
              className="inline-flex items-center gap-2 rounded-xl border border-live/40 bg-live/10 px-3 py-2 text-sm font-semibold text-live hover:bg-live/20 focus-visible:outline-2 focus-visible:outline-live"
            >
              <ShieldCheck size={16} aria-hidden="true" />
              {onAdminPage ? 'Scorecard' : 'Admin panel'}
            </Link>
          )}
          <div className="hidden text-right sm:block">
            <p className="text-sm font-medium leading-tight">{user?.name}</p>
            <p className="text-xs uppercase tracking-wide text-slate-400">{user?.role}</p>
          </div>
          <button
            type="button"
            onClick={logout}
            className="inline-flex items-center gap-2 rounded-xl border border-ink-600 px-3 py-2 text-sm text-slate-200 transition hover:bg-ink-800 focus-visible:outline-2 focus-visible:outline-live"
            aria-label="Log out"
          >
            <LogOut size={16} aria-hidden="true" />
            <span className="hidden sm:inline">Log out</span>
          </button>
        </div>
      </div>
    </header>
  );
}