import { createSlice, type PayloadAction } from '@reduxjs/toolkit'

export interface User {
  uid: string
  email: string | null
  name: string | null
  /** Tried the site without an account; what they book can only be seen in this browser. */
  guest: boolean
}

/** undefined: still finding out. null: nobody is signed in. */
interface AccountState {
  user: User | null | undefined
}

export const accountSlice = createSlice({
  name: 'account',
  initialState: { user: undefined } as AccountState,
  reducers: {
    userChanged(state, { payload }: PayloadAction<User | null>) {
      state.user = payload
    },
  },
})
