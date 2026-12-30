import { button, buyBestSeat, dialog, event, eventPath, expect, join, newEmail, openAsGuest, readCode, scan, test } from './helpers'

// One after the other: they buy the best seat of the same stand.
test.describe.configure({ mode: 'default' })
const EAST = '?stand=east-upper'

test('the gate lets a ticket in once, and the page shows it', async ({ page }) => {
  await openAsGuest(page, await eventPath(EAST))
  await buyBestSeat(page)
  const code = await readCode(page)
  expect(code).toContain(`|${await event()}|1|`)
  expect(await scan(code)).toBe('ADMIT')
  expect(await scan(code)).toBe('ALREADY_USED')
  await page.evaluate(() => window.dispatchEvent(new Event('focus'))) // back to this tab
  await expect(page.getByText('Scanned in at')).toBeVisible()
  await expect(button(page, 'Cancel and refund')).toHaveCount(0)
})

test('a ticket sent to a friend gets a new code, and the old one stops working', async ({ page, browser }) => {
  const [asha, ben] = [newEmail('asha'), newEmail('ben')]
  const friend = await (await browser.newContext()).newPage()
  await friend.goto('/tickets')
  await join(friend, ben)
  await expect(friend.getByText('No tickets yet')).toBeVisible()
  await page.goto(await eventPath('?stand=east-lower'))
  await join(page, asha)
  await buyBestSeat(page)
  const old = await readCode(page)

  await button(page, 'Send to a friend').click()
  const to = dialog(page).getByRole('textbox')
  const send = button(page, 'Send ticket')
  for (const [typed, problem] of [['ben', 'isn’t a complete email'], [asha, 'your own email'], ['nobody@example.com', 'No TicketBooker account uses']] as const) {
    await to.fill(typed)
    await send.click()
    await expect(dialog(page).getByText(problem)).toBeVisible()
  }
  await to.fill(ben)
  const answer = page.waitForResponse(/\/transfer$/)
  await send.click()
  expect(await (await answer).json()).toMatchObject({ qr: null }) // the new code is the friend's alone
  await expect(page.getByText(`was sent to ${ben}`)).toBeVisible()
  await expect(page.getByText('No tickets yet')).toBeVisible()

  await friend.reload()
  await expect(friend.getByText(`Sent to you by ${asha}`)).toBeVisible()
  const fresh = await readCode(friend)
  expect(await scan(old)).toBe('OLD_COPY')
  expect(await scan(fresh)).toBe('ADMIT')
})

test('a cancelled ticket is refunded, refused at the gate, and its seat is back on sale', async ({ page }) => {
  await openAsGuest(page, await eventPath(EAST))
  await buyBestSeat(page)
  const code = await readCode(page)
  const seat = await page.getByRole('link', { name: 'See the view' }).getAttribute('href')
  await button(page, 'Cancel and refund').click()
  await button(page, 'Keep it').click()
  await expect(dialog(page)).toHaveCount(0)
  await button(page, 'Cancel and refund').click()
  await button(page, 'Cancel booking').click()
  await expect(page.getByText(/€\d+ was refunded to Visa •••• 4242/)).toBeVisible()
  await expect(page.getByRole('img', { name: /^QR code/ })).toHaveCount(0)
  expect(await scan(code)).toBe('CANCELLED')
  await page.goto(seat!)
  await expect(button(page, 'Hold this seat')).toBeVisible()
})

test('a ticket scanned while you decide can’t be cancelled', async ({ page }) => {
  await openAsGuest(page, await eventPath(EAST))
  await buyBestSeat(page)
  const code = await readCode(page)
  await button(page, 'Cancel and refund').click()
  await scan(code)
  await button(page, 'Cancel booking').click()
  await expect(page.getByText('already been scanned at the gate')).toBeVisible()
  await button(page, 'Keep it').click()
  await expect(page.getByText('Scanned in at')).toBeVisible()
})

test('tickets open without a connection, until you sign out', async ({ page, context }) => {
  await openAsGuest(page, await eventPath(EAST))
  await buyBestSeat(page)
  const code = await readCode(page)
  await page.evaluate(() => navigator.serviceWorker.ready)
  await context.setOffline(true)
  await page.goto('/tickets')
  await expect(page.getByText('Can’t reach the booking server')).toBeVisible()
  expect(await readCode(page)).toBe(code)
  await expect(button(page, 'Cancel and refund')).toHaveCount(0) // that takes the server

  await context.setOffline(false) // the page notices by itself
  await expect(button(page, 'Cancel and refund')).toBeVisible()
  page.once('dialog', (d) => void d.accept())
  await button(page, 'Sign out').click()
  await expect(page.getByText('Sign in to see your tickets')).toBeVisible()
  expect(await page.evaluate(() => localStorage.getItem('ticketbooker.tickets'))).toBeNull()
})
