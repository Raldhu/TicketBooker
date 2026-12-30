import { button, confirmEmail, eventPath, expect, newEmail, openAsGuest, pay, seatsAreLive, signIn, signUp, test } from './helpers'

test('an email account works once it’s confirmed, and its basket is on every device', async ({ page, browser }) => {
  const email = newEmail('asha')
  const path = await eventPath('?stand=west-upper')
  await page.goto(path)
  await signUp(page, email)
  await button(page, 'I’ve confirmed it').click()
  await signIn(page, email)
  await expect(page.getByRole('heading', { name: 'Confirm your email' })).toBeVisible() // not yet, it isn't
  await confirmEmail(email)
  await button(page, 'I’ve confirmed it').click()
  await signIn(page, email, 'wrong-password')
  await expect(page.getByText('Wrong email or password')).toBeVisible()
  await signIn(page, email)
  await seatsAreLive(page)

  const phone = await (await browser.newContext()).newPage()
  await phone.goto(path)
  await signIn(phone, email)
  await seatsAreLive(phone)
  await button(page, 'Hold 2 together').click()
  await expect(phone.getByText('2 of 6 seats held')).toBeVisible()
  await button(page, /^Pay €/).click()
  await pay(page, 'Succeeds')
  await expect(phone.getByText('Your payment went through')).toBeVisible()
})

test('signs in with Google', async ({ page }) => {
  await page.goto('/sign-in')
  const opened = page.waitForEvent('popup')
  await button(page, 'Continue with Google').click()
  const popup = await opened
  // The emulator's stand-in for Google's own page. Its styles come from the internet and hide the
  // buttons while they load, so this presses them without looking.
  await popup.waitForLoadState('load')
  for (const id of ['add-account-button', 'autogen-button', 'sign-in']) await popup.locator(`#${id}`).dispatchEvent('click')
  await expect(button(page, 'Sign out')).toBeVisible()
})

test('a guest is warned before leaving, because there’s no way back', async ({ page }) => {
  await openAsGuest(page, await eventPath())
  await page.goto('/')
  await expect(page.getByText('Guest', { exact: true })).toBeVisible()
  page.once('dialog', (d) => void d.dismiss())
  await button(page, 'Sign out').click()
  await expect(page.getByText('Guest', { exact: true })).toBeVisible()
  page.once('dialog', (d) => void d.accept())
  await button(page, 'Sign out').click()
  await expect(page.getByRole('link', { name: 'Sign in' })).toBeVisible()
})
