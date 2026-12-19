import { clockTime, dateParts, partsOfDay } from './shopTime'

/** A strip of days, one radio each. Used when booking and when changing a time. */
export function DayPicker({ dates, value, onChange }: { dates: string[]; value: string; onChange: (date: string) => void }) {
  return (
    <fieldset>
      <legend>Day</legend>
      <div className="days">
        {dates.map((date) => {
          const parts = dateParts(date)
          return (
            <label className="choice" key={date}>
              <input
                type="radio"
                name="date"
                aria-label={parts.long}
                checked={value === date}
                onChange={() => onChange(date)}
              />
              <span>{parts.weekday}</span>
              <strong>{parts.day}</strong>
              <span>{parts.month}</span>
            </label>
          )
        })}
      </div>
    </fieldset>
  )
}

/** Free times grouped into morning, afternoon and evening. */
export function TimeGrid({
  slots,
  picked,
  onPick,
}: {
  slots: string[]
  picked?: string
  onPick: (slot: string) => void
}) {
  return (
    <div className="ledger">
      {partsOfDay(slots).map((part) => (
        <div key={part.name}>
          <h3>{part.name}</h3>
          <ul className="times">
            {part.slots.map((slot) => (
              <li key={slot}>
                <button type="button" className="quiet" aria-pressed={picked === slot} onClick={() => onPick(slot)}>
                  {clockTime(slot)}
                </button>
              </li>
            ))}
          </ul>
        </div>
      ))}
    </div>
  )
}
