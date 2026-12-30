/**
 * The payment sandbox's cards (from Payments.kt). The card is checked here in the browser and only a
 * token goes to the server, as with a real payment provider: card numbers never leave the page.
 */
export const TEST_CARDS = [
  { number: '4242424242424242', description: 'Succeeds', outcome: 'approve' },
  { number: '5555555555554444', description: 'Succeeds (Mastercard)', outcome: 'approve' },
  { number: '4000000000003220', description: 'Asks you to verify', outcome: 'authenticate' },
  { number: '4000000000000002', description: 'Declined', outcome: 'decline' },
  { number: '4000000000009995', description: 'Insufficient funds', outcome: 'insufficient_funds' },
] as const

export type CardField = 'number' | 'expiry' | 'cvc'
export type CardCheck = { ok: true; token: string } | { ok: false; field: CardField; message: string }

export const digits = (text: string) => text.replace(/\D/g, '')

export function cardBrand(number: string): 'Visa' | 'Mastercard' | 'Amex' | 'Card' {
  const d = digits(number)
  const two = Number(d.slice(0, 2))
  const four = Number(d.slice(0, 4))
  if (d.startsWith('4')) return 'Visa'
  if ((two >= 51 && two <= 55) || (four >= 2221 && four <= 2720)) return 'Mastercard'
  return two === 34 || two === 37 ? 'Amex' : 'Card'
}

export function luhnValid(number: string): boolean {
  const d = digits(number)
  if (d.length < 12 || d.length > 19) return false
  const sum = [...d].reverse().reduce((total, c, i) => {
    const n = Number(c) * (i % 2 === 1 ? 2 : 1)
    return total + (n > 9 ? n - 9 : n)
  }, 0)
  return sum % 10 === 0
}

export function checkCard(card: Record<CardField, string>, now: Date): CardCheck {
  const invalid = (field: CardField, message: string): CardCheck => ({ ok: false, field, message })
  const number = digits(card.number)
  if (number.length < 12) return invalid('number', 'Enter the full card number')
  if (!luhnValid(number)) return invalid('number', 'That card number isn’t valid')
  const testCard = TEST_CARDS.find((c) => c.number === number)
  if (!testCard) return invalid('number', 'Test mode: use one of the test cards below. Real cards are never charged.')

  const expiry = digits(card.expiry)
  const month = Number(expiry.slice(0, 2))
  const year = 2000 + Number(expiry.slice(2))
  if (expiry.length !== 4 || month < 1 || month > 12) return invalid('expiry', 'Enter the expiry as MM/YY')
  // A card works until the end of its month.
  if (new Date(year, month, 1) <= now) return invalid('expiry', 'This card has expired')

  const brand = cardBrand(number)
  const cvcLength = brand === 'Amex' ? 4 : 3
  if (digits(card.cvc).length !== cvcLength) return invalid('cvc', `Enter the ${cvcLength}-digit security code`)
  return { ok: true, token: `tok_test_${testCard.outcome}_${brand.toLowerCase()}_${number.slice(-4)}` }
}
