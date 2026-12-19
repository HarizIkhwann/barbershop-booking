import { useCallback, useEffect, useState } from 'react'
import { getJson } from './api'
import BookingsTab, { type Barber, type Preset } from './OwnerBookings'
import BarbersTab from './OwnerBarbers'
import RefundsTab from './OwnerRefunds'
import ServicesTab from './OwnerServices'
import TimeOffTab from './OwnerTimeOff'
import { staffPost } from './staffApi'
import { Notice } from './ui'

type Tab = 'bookings' | 'timeoff' | 'refunds' | 'services' | 'barbers'

/** The owner's page: bookings, time off, refunds, services and barbers. */
function OwnerView({ name, onLoggedOut }: { name: string; onLoggedOut: () => void }) {
  const [tab, setTab] = useState<Tab>('bookings')
  const [barbers, setBarbers] = useState<Barber[]>([])
  const [due, setDue] = useState<number>()
  const [preset, setPreset] = useState<{ id: number; filters: Preset }>()
  const [problem, setProblem] = useState<string>()

  const loadBarbers = useCallback(() => {
    getJson<Barber[]>('/api/barbers').then(setBarbers).catch(() => {})
  }, [])

  useEffect(() => {
    loadBarbers()
    getJson<{ due: number }>('/api/admin/refunds')
      .then((found) => setDue(found.due))
      .catch(() => {})
  }, [loadBarbers])

  const showBookings = useCallback((filters: Preset) => {
    setPreset((current) => ({ id: (current?.id ?? 0) + 1, filters }))
    setTab('bookings')
  }, [])

  async function logOut() {
    try {
      const response = await staffPost('/api/staff/logout')
      if (response.ok || response.status === 401) return onLoggedOut()
    } catch {
      // Falls through to the message.
    }
    setProblem('We could not log you out. Try again.')
  }

  const tabs: [Tab, string][] = [
    ['bookings', 'Bookings'],
    ['timeoff', 'Time off'],
    ['refunds', due ? `Refunds (${due} due)` : 'Refunds'],
    ['services', 'Services'],
    ['barbers', 'Barbers'],
  ]

  return (
    <>
      <div className="who">
        <p>
          Signed in as <strong>{name}</strong>, owner
        </p>
        <button type="button" className="quiet" onClick={logOut}>
          Log out
        </button>
      </div>
      <nav className="tabs" aria-label="Owner sections">
        {tabs.map(([id, label]) => (
          <button key={id} type="button" className="quiet" aria-current={tab === id ? 'page' : undefined} onClick={() => setTab(id)}>
            {label}
          </button>
        ))}
      </nav>
      {problem && (
        <Notice tone="error" alert>
          {problem}
        </Notice>
      )}
      {tab === 'bookings' && <BookingsTab key={preset?.id ?? 0} preset={preset?.filters} barbers={barbers} onLoggedOut={onLoggedOut} />}
      {tab === 'timeoff' && <TimeOffTab barbers={barbers} onLoggedOut={onLoggedOut} onShowBookings={showBookings} />}
      {tab === 'services' && <ServicesTab onLoggedOut={onLoggedOut} />}
      {tab === 'barbers' && <BarbersTab onLoggedOut={onLoggedOut} onShowBookings={showBookings} onChanged={loadBarbers} />}
      {tab === 'refunds' && <RefundsTab onLoggedOut={onLoggedOut} onDue={setDue} />}
    </>
  )
}

export default OwnerView
