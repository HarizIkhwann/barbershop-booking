// Dates and times are always the shop's, whatever time zone the visitor is in.
const SHOP_ZONE = 'Asia/Kuala_Lumpur'
const DAYS_AHEAD = 14

/** Today and the next 14 days in the shop, as YYYY-MM-DD. */
export function bookableDates(now = new Date()): string[] {
  const today = new Intl.DateTimeFormat('en-CA', { timeZone: SHOP_ZONE }).format(now)
  return Array.from({ length: DAYS_AHEAD + 1 }, (_, i) => {
    const day = new Date(`${today}T00:00:00Z`)
    day.setUTCDate(day.getUTCDate() + i)
    return day.toISOString().slice(0, 10)
  })
}

export function dateParts(date: string) {
  const day = new Date(`${date}T00:00:00Z`)
  const format = (options: Intl.DateTimeFormatOptions) =>
    new Intl.DateTimeFormat('en-MY', { ...options, timeZone: 'UTC' }).format(day)
  return {
    weekday: format({ weekday: 'short' }),
    day: format({ day: 'numeric' }),
    month: format({ month: 'short' }),
    long: format({ weekday: 'long', day: 'numeric', month: 'long' }),
  }
}

/** "2027-01-04T14:15:00+08:00" becomes "2:15 pm". The server already sends shop time. */
export function clockTime(slot: string): string {
  const hour = Number(slot.slice(11, 13))
  return `${hour % 12 || 12}:${slot.slice(14, 16)} ${hour < 12 ? 'am' : 'pm'}`
}

export function partsOfDay(slots: string[]) {
  const hour = (slot: string) => Number(slot.slice(11, 13))
  return [
    { name: 'Morning', slots: slots.filter((s) => hour(s) < 12) },
    { name: 'Afternoon', slots: slots.filter((s) => hour(s) >= 12 && hour(s) < 17) },
    { name: 'Evening', slots: slots.filter((s) => hour(s) >= 17) },
  ].filter((part) => part.slots.length > 0)
}

export const money = (sen: number) => `RM${(sen / 100).toFixed(sen % 100 ? 2 : 0)}`

/** A date moved by whole days, as YYYY-MM-DD. */
export function addDays(date: string, days: number) {
  const day = new Date(`${date}T00:00:00Z`)
  day.setUTCDate(day.getUTCDate() + days)
  return day.toISOString().slice(0, 10)
}

/** "2027-01-07T14:00:00+08:00" becomes "Thursday, 7 January, 2:00 pm". */
export function dateAndTime(slot: string): string {
  return `${dateParts(slot.slice(0, 10)).long}, ${clockTime(slot)}`
}
