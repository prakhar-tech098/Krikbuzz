import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Loader2, Radio } from 'lucide-react';
import { useAuth } from '../context/AuthContext.jsx';
import { errorMessage } from '../services/api.js';

const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export default function Signup() {
  const { signup } = useAuth();
  const navigate = useNavigate();
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [errors, setErrors] = useState({});
  const [serverError, setServerError] = useState(null);
  const [submitting, setSubmitting] = useState(false);

  function validate() {
    const next = {};
    if (!name.trim()) next.name = 'Name is required.';
    else if (name.trim().length > 100) next.name = 'Name must be at most 100 characters.';
    if (!EMAIL_PATTERN.test(email.trim())) next.email = 'Enter a valid email address.';
    if (password.length < 8 || password.length > 72) next.password = 'Password must be 8 to 72 characters.';
    setErrors(next);
    return Object.keys(next).length === 0;
  }

  async function handleSubmit(event) {
    event.preventDefault();
    setServerError(null);
    if (!validate()) return;

    setSubmitting(true);
    try {
      await signup(name.trim(), email.trim(), password);
      navigate('/', { replace: true });
    } catch (err) {
      setServerError(
        err.response?.status === 409
          ? 'An account with this email already exists.'
          : errorMessage(err, 'Could not create your account.'),
      );
    } finally {
      setSubmitting(false);
    }
  }

  const field = (id, label, type, value, setValue, autoComplete) => (
    <div>
      <label htmlFor={id} className="mb-1.5 block text-sm font-medium">{label}</label>
      <input
        id={id}
        type={type}
        className="input"
        autoComplete={autoComplete}
        value={value}
        onChange={(e) => setValue(e.target.value)}
        aria-invalid={Boolean(errors[id])}
        aria-describedby={errors[id] ? `${id}-error` : undefined}
      />
      {errors[id] && <p id={`${id}-error`} className="mt-1 text-xs text-red-300">{errors[id]}</p>}
    </div>
  );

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
            <h1 className="text-xl font-bold">Join the stands</h1>
            <p className="text-sm text-slate-400">Create a free fan account.</p>
          </div>

          {serverError && (
            <p className="rounded-xl bg-red-500/10 px-3 py-2 text-sm text-red-300" role="alert">{serverError}</p>
          )}

          {field('name', 'Name', 'text', name, setName, 'name')}
          {field('email', 'Email', 'email', email, setEmail, 'email')}
          {field('password', 'Password', 'password', password, setPassword, 'new-password')}

          <button type="submit" className="btn-primary w-full" disabled={submitting}>
            {submitting && <Loader2 className="animate-spin" size={16} aria-hidden="true" />}
            Create account
          </button>

          <p className="text-center text-sm text-slate-400">
            Already have an account?{' '}
            <Link to="/login" className="font-medium text-live hover:underline">Sign in</Link>
          </p>
        </form>
      </div>
    </main>
  );
}