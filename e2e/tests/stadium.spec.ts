import type { Page } from '@playwright/test'
import { button, eventPath, expect, openAsGuest, test } from './helpers'

/** A stand's price label, drawn over the 3D view once it's ready. */
const label = (page: Page, price: string) => page.getByRole('application').locator('span', { hasText: price })

async function openStadium(page: Page) {
  await openAsGuest(page, await eventPath())
  await expect(label(page, '€110')).toBeVisible({ timeout: 30_000 })
}
async function middle(page: Page, price: string) {
  const box = (await label(page, price).boundingBox())!
  return { x: box.x + box.width / 2, y: box.y + box.height / 2 }
}

test('with a mouse: a stand, a seat, and back', async ({ page }) => {
  await openStadium(page)
  const { x, y } = await middle(page, '€110')
  await page.mouse.move(x, y)
  await expect(label(page, '€110')).toHaveClass(/bg-gold/)
  await page.mouse.click(x, y)
  await expect(page).toHaveURL(/stand=opp-lower/)
  // The camera flies to the stand; click the middle of the view until it has arrived and hits a seat.
  const view = (await page.getByRole('application').boundingBox())!
  await expect(async () => {
    await page.mouse.click(view.x + view.width / 2, view.y + view.height / 2)
    await expect(page).toHaveURL(/seat=opp-lower-R\d+-S\d+/, { timeout: 1000 })
  }).toPass({ timeout: 25_000 })
  await expect(page.getByText(/Row \d+ · Seat \d+/)).toBeVisible()
  await page.goBack()
  await expect(page).toHaveURL(/stand=opp-lower/)
  await page.goBack()
  await expect(page.getByText('Choose a stand')).toBeVisible()
})

test('dragging turns the stadium and isn’t a click', async ({ page }) => {
  await openStadium(page)
  const before = await middle(page, '€110')
  await page.mouse.move(300, 350)
  await page.mouse.down()
  await page.mouse.move(420, 350, { steps: 4 })
  await page.mouse.up()
  await expect.poll(async () => {
    const now = await middle(page, '€110')
    return Math.hypot(now.x - before.x, now.y - before.y)
  }).toBeGreaterThan(40)
  expect(new URL(page.url()).search).toBe('')
})

test.describe('on a phone', () => {
  test.use({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true })

  test('the first tap shows a stand, the button opens it', async ({ page }) => {
    await openStadium(page)
    const { x, y } = await middle(page, '€120')
    await page.touchscreen.tap(x, y)
    await button(page, 'View seats').tap() // not click: a mouse leaving the 3D view clears the chosen stand
    await expect(page).toHaveURL(/stand=main-lower/)
  })
})

test('without a mouse: search, then a stand from the list', async ({ page }) => {
  await page.goto('/')
  await page.getByLabel('Search events').fill('wembley')
  await expect(page.getByRole('listitem')).toHaveCount(1)
  await openAsGuest(page, await eventPath())
  await button(page, /West Goal End · Upper/).focus()
  await page.keyboard.press('Enter')
  await expect(page).toHaveURL(/stand=west-upper/)
})

test('links that lead nowhere say so', async ({ page }) => {
  await page.goto('/book/nope')
  await expect(page.getByText('This event isn’t on sale')).toBeVisible()
  await page.goto('/nope')
  await expect(page.getByText('Page not found')).toBeVisible()
  await openAsGuest(page, await eventPath('?seat=nope'))
  await expect(page.getByText('Choose a stand')).toBeVisible()
})
