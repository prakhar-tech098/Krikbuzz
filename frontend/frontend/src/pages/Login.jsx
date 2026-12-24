import { useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { Loader2, Radio } from 'lucide-react';
import { useAuth } from '../context/AuthContext.jsx';
import { errorMessage } from '../services/api.js';

const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export default function Login() {
  const { login } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [errors, setErrors] = useState({});
  const [serverError, setServerError] = useState(null);
  const [submitting, setSubmitting] = useState(false);

  function validate() {
    const next = {};
    if (!EMAIL_PATTERN.test(email.trim())) next.email = 'Enter a valid email address.';
    if (!password) next.password = 'Password is required.';
    setErrors(next);
    return Object.keys(next).length === 0;
  }

  async function handleSubmit(event) {
    event.preventDefault();
    setServerError(null);
    if (!validate()) return;

    setSubmitting(true);
    try {
            const session = await login(email.trim(), password);
      navigate(session.user?.role === 'ADMIN' ? '/admin' : location.state?.from || '/', { replace: true });
    } catch (err) {
      setServerError(
        err.response?.status === 401 ? 'Invalid email or password.' : errorMessage(err, 'Could not sign in.'),
      );
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <main className="grid min-h-screen place-items-center px-4 py-10">
      <div className="w-full max-w-md">
        <div className="mb-6 flex items-center justify-center gap-2">
          <span className="grid h-11 w-11 place-items-center rounded-xl bg-live/15 text-live">
            <Radio size={24} aria-hidden="true" />
          </span>
          <span className="text-2xl font-bold">
            Krikbuzz<span className="text-live"> Live</span>
          </span>
        </div>

        <form onSubmit={handleSubmit} noValidate className="card space-y-4 p-6">
          <div>
            <h1 className="text-xl font-bold">Welcome back</h1>
            <p className="text-sm text-slate-400">Sign in to follow the match, predict and chat.</p>
          </div>

          {serverError && (
            <p className="rounded-xl bg-red-500/10 px-3 py-2 text-sm text-red-300" role="alert">{serverError}</p>
          )}

          <div>
            <label htmlFor="email" className="mb-1.5 block text-sm font-medium">Email</label>
            <input
              id="email"
              type="email"
              className="input"
              autoComplete="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              aria-invalid={Boolean(errors.email)}
              aria-describedby={errors.email ? 'email-error' : undefined}
            />
            {errors.email && <p id="email-error" className="mt-1 text-xs text-red-300">{errors.email}</p>}
          </div>

          <div>
            <label htmlFor="password" className="mb-1.5 block text-sm font-medium">Password</label>
            <input
              id="password"
              type="password"
              className="input"
              autoComplete="current-password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              aria-invalid={Boolean(errors.password)}
              aria-describedby={errors.password ? 'password-error' : undefined}
            />
            {errors.password && <p id="password-error" className="mt-1 text-xs text-red-300">{errors.password}</p>}
          </div>

          <button type="submit" className="btn-primary w-full" disabled={submitting}>
            {submitting && <Loader2 className="animate-spin" size={16} aria-hidden="true" />}
            Sign in
          </button>

          <p className="text-center text-sm text-slate-400">
            New here?{' '}
            <Link to="/signup" className="font-medium text-live hover:underline">Create an account</Link>
          </p>
        </form>
      </div>
    </main>
  );
}