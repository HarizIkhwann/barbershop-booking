import { useEffect, useState } from 'react'
import { loadAttempt } from './attempt'
import { Notice } from './ui'

/** Where Stripe's back arrow leads. While the hold lasts, the visitor can return to the same payment page. */
function PaymentCancelled() {
  const [attempt] = useState(loadAttempt)
  const [now, setNow] = useState(() => Date.now())
  const left = attempt?.checkoutUrl && attempt.holdEndsAt ? attempt.holdEndsAt - now : 0

  useEffect(() => {
    if (left <= 0) return
    const timer = window.setTimeout(() => setNow(Date.now()), left)
    return () => window.clearTimeout(timer)
  }, [left])

  if (attempt?.checkoutUrl && left > 0) {
    const minutes = Math.ceil(left / 60000)
    return (
      <div className="paper">
        <p>
          You have not been charged. Your time is still held for about {minutes} {minutes === 1 ? 'minute' : 'minutes'}.
        </p>
        <div className="actions">
          <a className="btn" href={attempt.checkoutUrl}>
            Continue to payment
          </a>
        </div>
      </div>
    )
  }
  return (
    <div className="paper">
      <Notice>You have not been charged. The hold has ended, so pick a time again.</Notice>
      <a className="btn" href="/">
        Pick a time
      </a>
    </div>
  )
}

export default PaymentCancelled
