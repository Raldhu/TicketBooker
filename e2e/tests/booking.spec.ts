import { button, call, dialog, event, eventPath, expect, openAsGuest, pay, SHORT_HOLDS, test } from './helpers'

// Each test has a stand to itself, so they can run side by side.

test('holds two seats together; a declined card can be tried again', async ({ page }) => {
  await openAsGuest(page, await eventPath('?stand=main-lower'))
  await button(page, 'Hold 2 together').click()
  await expect(page.getByText('2 of 6 seats held')).toBeVisible()
  await button(page, 'Pay €240').click()
  await dialog(page).getByRole('button', { name: 'Pay €240' }).click()
  await expect(page.getByText('Enter the full card number')).toBeVisible()
  await pay(page, 'Declined')
  await expect(page.getByText('Your card was declined')).toBeVisible()
  await pay(page, 'Succeeds')
  await expect(page.getByText('Your 2 seats are booked')).toBeVisible()
  await button(page, 'Done').click()
  await expect(page.getByText('Booked by you')).toBeVisible()
  await expect(page.getByText('seats held')).toHaveCount(0)
})

test('a card that asks for verification: failed, then approved', async ({ page }) => {
  await openAsGuest(page, await eventPath('?stand=main-upper'))
  await button(page, 'Hold 2 together').click()
  await button(page, /^Pay €/).click()
  await pay(page, 'Asks you to verify')
  await button(page, 'Fail the check').click()
  await expect(page.getByText('Card verification failed')).toBeVisible()
  await dialog(page).getByRole('button', { name: /^Pay €\d+$/ }).click()
  await button(page, 'Approve payment').click()
  await expect(page.getByText('Your 2 seats are booked')).toBeVisible()
})

test('a hold that runs out closes the checkout and frees the seats', async ({ page }) => {
  await openAsGuest(page, SHORT_HOLDS + (await eventPath('?stand=main-lower')))
  await button(page, 'Hold 2 together').click()
  await button(page, /^Pay €/).click()
  await expect(dialog(page)).toBeVisible()
  await expect(page.getByText('Your hold on your 2 seats expired')).toBeVisible()
  await expect(dialog(page)).toHaveCount(0)
  await expect(button(page, 'Hold this seat')).toBeVisible()
})

test('two people after the same seats: one gets them, the other can try again', async ({ page, browser }) => {
  const other = await (await browser.newContext()).newPage()
  const path = await eventPath('?stand=opp-lower')
  await Promise.all([openAsGuest(page, path), openAsGuest(other, path)])
  // Keep back both requests until both are there, so they really collide.
  let arrived = 0
  let release = () => {}
  const both = new Promise<void>((resolve) => (release = resolve))
  for (const p of [page, other]) {
    await p.route('**/holds', async (route) => {
      if (++arrived === 2) release()
      await both
      await route.continue()
    })
  }
  await Promise.all([page, other].map((p) => button(p, 'Hold 2 together').click()))
  const lost = (p: typeof page) => p.getByText('Someone else just took').waitFor().then(() => p)
  const loser = await Promise.any([lost(page), lost(other)])
  await expect((loser === page ? other : page).getByText('2 of 6 seats held')).toBeVisible()
  await expect(loser.getByText('seats held')).toHaveCount(0)
  await button(loser, 'Hold 2 together').click()
  await expect(loser.getByText('2 of 6 seats held')).toBeVisible()
})

test('six seats at most; they survive a reload, and can be let go', async ({ page }) => {
  await openAsGuest(page, await eventPath('?stand=opp-upper'))
  for (let i = 0; i < 4; i++) await button(page, 'More seats').click()
  await button(page, 'Hold 6 together').click()
  await expect(page.getByText('6 of 6 seats held')).toBeVisible()
  await page.reload()
  await expect(page.getByText('6 of 6 seats held')).toBeVisible()
  await button(page, 'Release all').click()
  await expect(page.getByText('seats held')).toHaveCount(0)
})

test('someone else’s hold shows at once, and so does letting go', async ({ page }) => {
  const { claims } = await call<{ claims: Record<string, unknown> }>('another-buyer', 'GET', `/events/${await event()}/seats`)
  let n = 1
  while (claims[`west-lower-R9-S${n}`]) n++
  const seat = `west-lower-R9-S${n}`
  await openAsGuest(page, await eventPath(`?seat=${seat}`))
  await expect(button(page, 'Hold this seat')).toBeVisible()
  const { hold } = await call<{ hold: { id: string } }>('another-buyer', 'POST', `/events/${await event()}/holds`, { seatIds: [seat] })
  await expect(page.getByText('Someone is checking out')).toBeVisible()
  await call('another-buyer', 'DELETE', `/holds/${hold.id}`)
  await expect(button(page, 'Hold this seat')).toBeVisible()
})
