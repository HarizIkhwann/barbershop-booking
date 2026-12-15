import { useEffect, useRef, useState, type FormEvent } from 'react'
import type { Barber, Service } from './api'
import { attemptFor, forgetAttempt, HOLD_MS, saveAttempt } from './attempt'
import { clockTime, dateParts } from './shopTime'

type Props = {
  service: Service
  barber?: Barber
  date: string
  slot: string
  onTaken: () => void
}

const PROBLEMS: Record<number, string> = {
  400: 'Check your name, phone number and email, then try again.',
  503: 'Online payment is not set up yet, so we cannot take bookings.',
}

/** 429 means either too many attempts from this connection, or too many unpaid bookings. */
async function tooMany(response: Response) {
  const { code } = (await response.json().catch(() => ({}))) as { code?: string }
  if (code === 'unpaid_holds') {
    return 'You already have unpaid bookings. Pay for one, or try again in 10 minutes.'
  }
  const minutes = Math.ceil(Number(response.headers.get('Retry-After') ?? 600) / 60)
  return `Too many booking attempts. Try again in ${minutes} ${minutes === 1 ? 'minute' : 'minutes'}.`
}

function DetailsForm({ service, barber, date, slot, onTaken }: Props) {
  const [sending, setSending] = useState(false)
  const [problem, setProblem] = useState<string>()
  const form = useRef<HTMLFormElement>(null)

  // The list of times is long, so bring the form to the visitor.
  useEffect(() => {
    form.current?.scrollIntoView({ block: 'nearest' })
  }, [])

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    const details = {
      serviceId: service.id,
      barberId: barber?.id,
      startsAt: slot,
      name: fields.get('name'),
      phone: fields.get('phone'),
      email: fields.get('email'),
    }
    // The same details send the same key, so pressing Back from Stripe and trying again finds the same hold.
    const attempt = attemptFor(JSON.stringify(details))
    saveAttempt(attempt)
    const sentAt = Date.now()
    setSending(true)
    setProblem(undefined)
    try {
      const response = await fetch('/api/bookings', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'Idempotency-Key': attempt.key },
        body: JSON.stringify(details),
      })
      if (response.status === 409) {
        const { code } = (await response.json().catch(() => ({}))) as { code?: string }
        if (code !== 'in_progress') return onTaken()
        setProblem('Still starting your payment. Try again in a few seconds.')
        setSending(false)
        return
      }
      if (response.status === 422) forgetAttempt()
      if (!response.ok) {
        setProblem(
          response.status === 429
            ? await tooMany(response)
            : (PROBLEMS[response.status] ?? 'Payment could not start. Try again in a minute.'),
        )
        setSending(false)
        return
      }
      const { checkoutUrl } = (await response.json()) as { checkoutUrl: string }
      // A repeat gets the same page back, and the hold has not been extended.
      const holdEndsAt = attempt.checkoutUrl === checkoutUrl && attempt.holdEndsAt ? attempt.holdEndsAt : sentAt + HOLD_MS
      saveAttempt({ ...attempt, checkoutUrl, holdEndsAt })
      window.location.assign(checkoutUrl)
    } catch {
      setProblem('We could not reach the shop. Check your connection, then try again.')
      setSending(false)
    }
  }

  return (
    <form ref={form} onSubmit={submit}>
      <h2>
        {service.name} at {clockTime(slot)}
      </h2>
      <p>
        {dateParts(date).long}, with {barber?.displayName ?? 'whoever is free'}
      </p>
      <label>
        Name
        <input name="name" autoComplete="name" maxLength={100} required />
      </label>
      <label>
        Phone
        <input
          name="phone"
          type="tel"
          autoComplete="tel"
          pattern="\+?[0-9 \-]{8,20}"
          title="8 to 20 digits. Spaces and dashes are fine."
          required
        />
      </label>
      <label>
        Email
        <input name="email" type="email" autoComplete="email" maxLength={254} required />
      </label>
      <p>Your time is held for 10 minutes while you pay. The deposit comes off the price.</p>
      {problem && <p role="alert">{problem}</p>}
      <button type="submit" disabled={sending}>
        {sending ? 'Opening payment…' : 'Pay RM10 deposit'}
      </button>
    </form>
  )
}

export default DetailsForm
