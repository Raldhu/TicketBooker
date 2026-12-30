import { expect, test as base, type Locator, type Page } from '@playwright/test'
import jsQR from 'jsqr'
import { PNG } from 'pngjs'

const API = 'http://127.0.0.1:18080'
const EMULATOR = 'http://127.0.0.1:19099'

/** The site where holds only last 6 seconds. */
export const SHORT_HOLDS = 'http://localhost:18081'

/** Fails a test when the page throws, even if what it checks still worked. */
export const test = base.extend<{ noPageErrors: void }>({
  noPageErrors: [async ({ page }, use, info) => {
    const errors: string[] = []
    page.on('pageerror', (e) => {
      if (info.project.name === '3d' || !e.message.includes('WebGL')) errors.push(e.message) // the other tests turn 3D off
    })
    await use()
    expect(errors, 'errors on the page').toEqual([])
  }, { auto: true }],
})
export { expect }

/** Calls the server directly, as another buyer or as the gate. */
export async function call<T>(userId: string, method: string, path: string, body?: unknown): Promise<T> {
  const response = await fetch(API + path, { method, headers: { 'X-User-Id': userId, 'Content-Type': 'application/json' }, body: body === undefined ? undefined : JSON.stringify(body) })
  if (!response.ok) throw new Error(`${method} ${path}: ${response.status} ${await response.text()}`)
  return (response.status === 204 ? null : await response.json()) as T
}

/** The address of the demo stadium's last event on sale, so that it doesn't kick off during a test. */
let eventId: string | undefined
export async function event(): Promise<string> {
  const events = await call<{ id: string; venueId: string; startsAtMillis: number }[]>('test', 'GET', '/events')
  return (eventId ??= events.filter((e) => e.venueId === 'demo-stadium').sort((a, b) => b.startsAtMillis - a.startsAtMillis)[0]!.id)
}
export const eventPath = async (search = '') => `/book/${await event()}${search}`

export const button = (page: Page, name: string | RegExp) => page.getByRole('button', { name, exact: typeof name === 'string' })
export const dialog = (page: Page) => page.getByRole('dialog')
export const seatsAreLive = (page: Page) => expect(page.getByText('Live: seats')).toBeVisible({ timeout: 20_000 })

export async function openAsGuest(page: Page, path: string) {
  await page.goto(path)
  await button(page, 'Continue as guest').click()
  await seatsAreLive(page)
}

/** Fills in the test card described as [card], and pays. */
export async function pay(page: Page, card: string) {
  await dialog(page).getByRole('button', { name: new RegExp(`\\d ${card}$`) }).click()
  await dialog(page).getByRole('button', { name: /^Pay €\d+$/ }).click()
}

/** From a stand's page to a paid ticket for its best free seat, and on to My tickets. */
export async function buyBestSeat(page: Page) {
  await button(page, 'Fewer seats').click()
  await button(page, 'Hold the best seat').click()
  await button(page, /^Pay €\d+$/).click()
  await pay(page, 'Succeeds')
  await button(page, 'Show the ticket').click()
  await expect(page).toHaveURL(/\/tickets\?ticket=TB-/)
}

/** The code on screen, read from its pixels like a scanner does. */
export async function readCode(page: Page): Promise<string> {
  const image: Locator = page.getByRole('img', { name: /^QR code/ })
  await expect(image).toHaveCount(1)
  const png = PNG.sync.read(await image.screenshot())
  const code = jsQR(new Uint8ClampedArray(png.data), png.width, png.height)
  expect(code, 'a readable QR code').not.toBeNull()
  return code!.data
}

/** Shows [code] at the gate. */
export const scan = async (code: string) => (await call<{ verdict: string }>('gate', 'POST', '/gate/scan', { code })).verdict

const PASSWORD = 'correct-horse'
let people = 0
export const newEmail = (name: string) => `${name}.${process.pid}.${Date.now()}.${people++}@example.com`

export async function signUp(page: Page, email: string) {
  await button(page, 'Create an account').click()
  await page.getByLabel('Your name').fill('Asha Rao')
  await page.getByLabel('Email').fill(email)
  await page.getByLabel(/^Password/).fill(PASSWORD)
  await button(page, 'Create account').click()
  await expect(page.getByRole('heading', { name: 'Confirm your email' })).toBeVisible()
}

/** Opens the link in the email that Firebase "sent" to [email]. */
export async function confirmEmail(email: string) {
  const response = await fetch(`${EMULATOR}/emulator/v1/projects/demo-ticketbooker/oobCodes`)
  const { oobCodes } = (await response.json()) as { oobCodes: { email: string; oobLink: string }[] }
  await fetch(oobCodes.filter((o) => o.email === email).at(-1)!.oobLink)
}

export async function signIn(page: Page, email: string, password = PASSWORD) {
  await page.getByLabel('Email').fill(email)
  await page.getByLabel('Password').fill(password)
  await button(page, 'Sign in').click()
}

/** Signs up on the page's sign-in form, confirms the address, and signs in. */
export async function join(page: Page, email: string) {
  await signUp(page, email)
  await confirmEmail(email)
  await button(page, 'I’ve confirmed it').click()
  await signIn(page, email)
}
