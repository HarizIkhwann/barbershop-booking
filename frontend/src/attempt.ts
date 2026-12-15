/**
 * The booking the visitor last sent, kept for this tab only. The key lets the server recognise a repeat of the
 * same booking, and the payment page lets the "payment cancelled" page offer a way back.
 */
export type Attempt = { fingerprint: string; key: string; checkoutUrl?: string; holdEndsAt?: number }

/** Matches the hold on the server. */
export const HOLD_MS = 10 * 60 * 1000

const STORAGE_KEY = 'booking-attempt'

export function loadAttempt(): Attempt | undefined {
  try {
    return (JSON.parse(sessionStorage.getItem(STORAGE_KEY) ?? 'null') as Attempt | null) ?? undefined
  } catch {
    return undefined
  }
}

export function saveAttempt(attempt: Attempt) {
  try {
    sessionStorage.setItem(STORAGE_KEY, JSON.stringify(attempt))
  } catch {
    // Private browsing can refuse storage. Booking still works, only without the shortcut.
  }
}

export function forgetAttempt() {
  try {
    sessionStorage.removeItem(STORAGE_KEY)
  } catch {
    // Nothing to forget.
  }
}

/** The same details keep their key. Other details get a new one. */
export function attemptFor(fingerprint: string): Attempt {
  const saved = loadAttempt()
  return saved?.fingerprint === fingerprint ? saved : { fingerprint, key: crypto.randomUUID() }
}
