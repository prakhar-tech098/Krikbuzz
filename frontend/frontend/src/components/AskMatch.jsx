import { useEffect, useRef, useState } from 'react';
import { Bot, Loader2, Send, Sparkles } from 'lucide-react';
import { askApi, errorMessage } from '../services/api.js';

const SUGGESTIONS = [
  'Who is the top scorer?',
  'What is the current run rate?',
  'How many wickets have fallen?',
  'What happened in the last over?',
];

export default function AskMatch() {
  const [question, setQuestion] = useState('');
  const [thread, setThread] = useState([]); // { id, question, answer?, error? }
  const [loading, setLoading] = useState(false);
  const endRef = useRef(null);

  useEffect(() => {
    endRef.current?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
  }, [thread, loading]);

  async function ask(rawQuestion) {
    const q = rawQuestion.trim();
    if (!q || loading) return;

    const id = Date.now();
    setThread((prev) => [...prev, { id, question: q }]);
    setQuestion('');
    setLoading(true);
    try {
      const { data } = await askApi.ask(q);
      setThread((prev) => prev.map((item) => (item.id === id ? { ...item, answer: data.answer } : item)));
    } catch (err) {
      setThread((prev) =>
        prev.map((item) =>
          item.id === id ? { ...item, error: errorMessage(err, 'The assistant could not answer right now.') } : item,
        ),
      );
    } finally {
      setLoading(false);
    }
  }

  return (
    <section className="card flex flex-col" aria-labelledby="ask-title">
      <h2 id="ask-title" className="section-title">
        <Bot size={16} className="text-live" aria-hidden="true" /> Ask the match
      </h2>

      <div className="mb-3 flex flex-wrap gap-2">
        {SUGGESTIONS.map((s) => (
          <button
            key={s}
            type="button"
            disabled={loading}
            onClick={() => ask(s)}
            className="rounded-full border border-ink-600 bg-ink-800 px-3 py-1.5 text-xs text-slate-200 transition hover:border-live hover:text-live focus-visible:outline-2 focus-visible:outline-live disabled:opacity-50"
          >
            {s}
          </button>
        ))}
      </div>

      <div className="h-64 space-y-3 overflow-y-auto rounded-xl bg-ink-950/50 p-3" aria-live="polite" aria-label="Conversation">
        {thread.length === 0 && !loading && (
          <p className="flex items-center gap-2 text-sm text-slate-500">
            <Sparkles size={16} aria-hidden="true" /> Answers use verified scorecard data only.
          </p>
        )}

        {thread.map((item) => (
          <div key={item.id} className="space-y-2">
            <p className="ml-auto max-w-[85%] rounded-2xl bg-live/15 px-3 py-2 text-sm">{item.question}</p>
            {item.answer && (
              <p className="max-w-[90%] rounded-2xl bg-ink-800 px-3 py-2 text-sm text-slate-100">{item.answer}</p>
            )}
            {item.error && (
              <p className="max-w-[90%] rounded-2xl bg-red-500/10 px-3 py-2 text-sm text-red-300" role="alert">
                {item.error}
              </p>
            )}
            {!item.answer && !item.error && (
              <p className="flex items-center gap-2 text-sm text-slate-400">
                <Loader2 className="animate-spin" size={16} aria-hidden="true" /> Checking the scorecard…
              </p>
            )}
          </div>
        ))}
        <div ref={endRef} />
      </div>

      <form
        onSubmit={(e) => {
          e.preventDefault();
          ask(question);
        }}
        className="mt-3 flex gap-2"
      >
        <label htmlFor="ask-input" className="sr-only">Ask a question about the match</label>
        <input
          id="ask-input"
          className="input"
          value={question}
          maxLength={300}
          onChange={(e) => setQuestion(e.target.value)}
          placeholder="Ask about the score, wickets, overs…"
          autoComplete="off"
        />
        <button type="submit" className="btn-primary shrink-0" disabled={!question.trim() || loading} aria-label="Ask">
          {loading ? <Loader2 className="animate-spin" size={16} aria-hidden="true" /> : <Send size={16} aria-hidden="true" />}
          <span className="hidden sm:inline">Ask</span>
        </button>
      </form>
    </section>
  );
}