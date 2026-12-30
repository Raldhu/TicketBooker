import { expect, it } from 'vitest'
import { signInProblem } from './signInProblem'

it('says what to change', () => {
  expect(signInProblem('ours', { firebaseProject: null })).toMatch('started without sign-in')
  expect(signInProblem('ours', {})).toMatch('started without sign-in') // a server from before it said
  expect(signInProblem('ours', { firebaseProject: 'theirs' })).toMatch(/ours.*theirs/)
  expect(signInProblem('ours', { firebaseProject: 'ours' })).toMatch('sign in again')
  expect(signInProblem(undefined, { firebaseProject: 'theirs' })).toMatch('no Firebase settings')
})
