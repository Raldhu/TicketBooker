import { expect, it } from 'vitest'
import { cardBrand, checkCard, luhnValid, TEST_CARDS } from './testCards'

const now = new Date(2026, 11, 30)
const check = (number: string, expiry = '12/30', cvc = '123') => checkCard({ number, expiry, cvc }, now)

it('makes the token the server knows for every test card', () => {
  expect(TEST_CARDS.map((c) => check(c.number))).toEqual([
    'tok_test_approve_visa_4242', 'tok_test_approve_mastercard_4444', 'tok_test_authenticate_visa_3220',
    'tok_test_decline_visa_0002', 'tok_test_insufficient_funds_visa_9995',
  ].map((token) => ({ ok: true, token })))
})

it('takes spaces, and refuses real cards and typing mistakes', () => {
  expect(check('4242 4242 4242 4242')).toMatchObject({ ok: true })
  expect(check('4242')).toMatchObject({ field: 'number' })
  expect(check('4242424242424241')).toMatchObject({ field: 'number', message: 'That card number isn’t valid' })
  expect(check('4111111111111111')).toMatchObject({ field: 'number', message: expect.stringContaining('Test mode') })
})

it('checks the expiry and security code', () => {
  expect(check('4242424242424242', '12/26')).toMatchObject({ ok: true }) // good until the month ends
  expect(check('4242424242424242', '11/26')).toMatchObject({ field: 'expiry', message: 'This card has expired' })
  expect(check('4242424242424242', '13/30')).toMatchObject({ field: 'expiry' })
  expect(check('4242424242424242', '1')).toMatchObject({ field: 'expiry' })
  expect(check('4242424242424242', '12/30', '12')).toMatchObject({ field: 'cvc' })
})

it('knows brands and checksums', () => {
  expect(['4', '51', '2221', '34', '6'].map(cardBrand)).toEqual(['Visa', 'Mastercard', 'Mastercard', 'Amex', 'Card'])
  expect(luhnValid('4242424242424242')).toBe(true)
  expect(luhnValid('4242424242424243')).toBe(false)
})
