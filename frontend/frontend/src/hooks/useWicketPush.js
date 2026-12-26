import { useCallback, useEffect, useState } from 'react';
import { MATCH_ID, errorMessage, pushApi } from '../services/api.js';

function urlBase64ToUint8Array(base64String) {
  const padding = '='.repeat((4 - (base64String.length % 4)) % 4);
  const base64 = (base64String + padding).replace(/-/g, '+').replace(/_/g, '/');
  return Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
}

export function useWicketPush(matchId = MATCH_ID) {
  const supported =
    typeof window !== 'undefined' &&
    'serviceWorker' in navigator &&
    'PushManager' in window &&
    'Notification' in window;

  const [enabled, setEnabled] = useState(false);
  const [publicKey, setPublicKey] = useState('');
  const [subscribed, setSubscribed] = useState(false);
  const [permission, setPermission] = useState(() =>
    supported ? Notification.permission : 'unsupported',
  );
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);

  // Check backend flag + existing browser subscription on mount
  useEffect(() => {
    if (!supported) return;
    let active = true;

    (async () => {
      try {
        const { data } = await pushApi.getPublicKey();
        if (!active) return;
        setEnabled(Boolean(data?.enabled && data?.publicKey));
        setPublicKey(data?.publicKey || '');

        const reg = await navigator.serviceWorker.getRegistration('/sw.js');
        if (reg) {
          const existing = await reg.pushManager.getSubscription();
          if (active) setSubscribed(Boolean(existing));
        }
      } catch {
        if (active) setEnabled(false);
      }
    })();

    return () => {
      active = false;
    };
  }, [supported]);

  const toggle = useCallback(async () => {
    if (!supported || !enabled || busy) return;
    setBusy(true);
    setError(null);

    try {
      const reg = await navigator.serviceWorker.register('/sw.js');
      await navigator.serviceWorker.ready;

      const existing = await reg.pushManager.getSubscription();

      if (existing && subscribed) {
        await pushApi.unsubscribe(existing.endpoint, matchId);
        await existing.unsubscribe();
        setSubscribed(false);
        return;
      }

      const perm = await Notification.requestPermission();
      setPermission(perm);
      if (perm !== 'granted') {
        setError('Notifications blocked in browser settings.');
        return;
      }

      const sub =
        existing ||
        (await reg.pushManager.subscribe({
          userVisibleOnly: true,
          applicationServerKey: urlBase64ToUint8Array(publicKey),
        }));

      const json = sub.toJSON();
      await pushApi.subscribe(json, matchId);
      setSubscribed(true);
    } catch (err) {
      setError(errorMessage(err, 'Could not update wicket alerts.'));
    } finally {
      setBusy(false);
    }
  }, [supported, enabled, busy, subscribed, publicKey, matchId]);

  return {
    available: supported && enabled,
    subscribed,
    denied: permission === 'denied',
    busy,
    error,
    toggle,
  };
}