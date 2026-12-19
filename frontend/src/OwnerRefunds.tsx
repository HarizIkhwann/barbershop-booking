import { useEffect, useState, type FormEvent } from 'react'
import { ApiError, getJson } from './api'
import { dateAndTime, money } from './shopTime'
import { staffPost } from './staffApi'
import { Badge, Field, Loading, Notice } from './ui'

type Refund = {
  paymentId: number
  amountSen: number
  status: 'REFUND_DUE' | 'REFUNDED'
  sessionId: string
  paidAt: string
  refundedAt: string | null
  refundedBy: string | null
  note: string | null
  customerName: string
  phone: string
  email: string | null
  serviceName: string
  barberName: string
  startsAt: string
}

/** Deposits to give back. The owner refunds in Stripe, then records it here. */
function RefundsTab({ onLoggedOut, onDue }: { onLoggedOut: () => void; onDue: (due: number) => void }) {
  const [done, setDone] = useState(false)
  const [list, setList] = useState<Refund[]>()
  const [version, setVersion] = useState(0)
  const [problem, setProblem] = useState<string>()
  const [notice, setNotice] = useState<string>()
  const [recording, setRecording] = useState<number>()
  const [sending, setSending] = useState(false)

  useEffect(() => {
    const controller = new AbortController()
    getJson<{ due: number; refunds: Refund[] }>(`/api/admin/refunds?status=${done ? 'done' : 'due'}`, controller.signal)
      .then((found) => {
        setList(found.refunds)
        onDue(found.due)
      })
      .catch((error) => {
        if (controller.signal.aborted) return
        if (error instanceof ApiError && error.status === 401) onLoggedOut()
        else setProblem('We could not load the refunds. Reload the page.')
      })
    return () => controller.abort()
  }, [done, version, onLoggedOut, onDue])

  function show(next: boolean) {
    setList(undefined)
    setProblem(undefined)
    setRecording(undefined)
    setDone(next)
  }

  async function record(refund: Refund, event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const note = String(new FormData(event.currentTarget).get('note') ?? '').trim()
    setSending(true)
    setProblem(undefined)
    setNotice(undefined)
    try {
      const response = await staffPost(`/api/admin/refunds/${refund.paymentId}/record`, { note: note || undefined })
      if (response.status === 401) return onLoggedOut()
      if (response.ok) {
        setNotice(`Recorded: ${money(refund.amountSen)} refunded to ${refund.customerName}`)
        setRecording(undefined)
        setVersion((n) => n + 1)
      } else if (response.status === 422) {
        setProblem('That payment is not waiting for a refund any more.')
        setRecording(undefined)
        setVersion((n) => n + 1)
      } else if (response.status === 400) {
        setProblem('The note is too long. Keep it under 200 characters.')
      } else {
        setProblem('That did not save. Reload the page, then try again.')
      }
    } catch {
      setProblem('We could not reach the shop. Check your connection, then try again.')
    }
    setSending(false)
  }

  return (
    <>
      <h2 className="title">Refunds</h2>
      <p className="muted">Refund the deposit in the Stripe dashboard first, then record it here.</p>
      <div className="daybar">
        <button type="button" className="quiet" aria-pressed={!done} onClick={() => show(false)}>
          Due
        </button>
        <button type="button" className="quiet" aria-pressed={done} onClick={() => show(true)}>
          Done
        </button>
      </div>
      {problem && (
        <Notice tone="error" alert>
          {problem}
        </Notice>
      )}
      {notice && <Notice tone="success">{notice}</Notice>}
      {!list ? (
        !problem && <Loading>Loading refunds…</Loading>
      ) : list.length === 0 ? (
        <Notice>{done ? 'No refunds recorded yet.' : 'No refunds are due.'}</Notice>
      ) : (
        <ul className="visits">
          {list.map((refund) => (
            <li key={refund.paymentId} className="visit">
              <span className="when">{money(refund.amountSen)}</span>
              <span className="what">
                <strong>
                  {refund.customerName}, {refund.serviceName} with {refund.barberName}
                </strong>
                <Badge tone={refund.status === 'REFUNDED' ? 'neutral' : 'warn'}>
                  {refund.status === 'REFUNDED' ? 'Refunded' : 'Refund due'}
                </Badge>
              </span>
              <span className="who-line">
                {refund.phone}
                {refund.email && ` · ${refund.email}`} · booking was for {dateAndTime(refund.startsAt)}
              </span>
              <span className="who-line">
                Paid {dateAndTime(refund.paidAt)} · Stripe checkout <code>{refund.sessionId}</code>
              </span>
              {refund.status === 'REFUNDED' && refund.refundedAt && (
                <span className="who-line">
                  Refunded {dateAndTime(refund.refundedAt)} by {refund.refundedBy}
                  {refund.note && ` · ${refund.note}`}
                </span>
              )}
              {refund.status === 'REFUND_DUE' && recording !== refund.paymentId && (
                <span className="actions">
                  <button
                    type="button"
                    onClick={() => {
                      setNotice(undefined)
                      setRecording(refund.paymentId)
                    }}
                    aria-label={`Mark refunded: ${refund.customerName}, ${money(refund.amountSen)}`}
                  >
                    Mark refunded
                  </button>
                </span>
              )}
              {recording === refund.paymentId && (
                <form className="move" onSubmit={(event) => record(refund, event)} aria-label={`Record refund for ${refund.customerName}`}>
                  <Field label="Note (optional)" hint="For example the Stripe refund id.">
                    <input name="note" type="text" maxLength={200} autoFocus />
                  </Field>
                  <div className="actions">
                    <button type="button" className="quiet" disabled={sending} onClick={() => setRecording(undefined)}>
                      Cancel
                    </button>
                    <button type="submit" disabled={sending}>
                      {sending ? 'Saving…' : 'Mark refunded'}
                    </button>
                  </div>
                </form>
              )}
            </li>
          ))}
        </ul>
      )}
    </>
  )
}

export default RefundsTab
