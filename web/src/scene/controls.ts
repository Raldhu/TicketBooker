import { MathUtils } from 'three'
import type { Venue } from '../venue/layout'
import { venueExtent } from '../venue/layout'
import { overviewPose, seatPose, slideLimit, standPose, type Pose } from './camera'
import type { View } from './view'

/** Where the user has dragged and zoomed the current view to. Starts afresh with every view. */
export interface Controls {
  yaw: number
  zoom: number
  slide: number
  lookYaw: number
  lookPitch: number
}

export const initialControls = (): Controls => ({ yaw: 0, zoom: 1, slide: 0, lookYaw: 0, lookPitch: 0 })

export function poseFor(venue: Venue, view: View, controls: Controls, aspect: number): Pose {
  switch (view.mode) {
    case 'overview': return overviewPose(aspect, controls.yaw, controls.zoom, venueExtent(venue), venue.field.sport)
    case 'stand': return standPose(view.stand, aspect, controls.zoom, controls.slide)
    case 'seat': return seatPose(view.seat, controls.lookYaw, controls.lookPitch)
  }
}

/** The view after dragging by (dx, dy) pixels. [metresPerPixel] makes seats follow the pointer in the stand view. */
export function drag(view: View, c: Controls, dx: number, dy: number, metresPerPixel: number): Controls {
  switch (view.mode) {
    case 'overview': return { ...c, yaw: c.yaw - dx * 0.005 }
    case 'stand': {
      const limit = slideLimit(view.stand)
      return { ...c, slide: MathUtils.clamp(c.slide + dx * metresPerPixel, -limit, limit) }
    }
    case 'seat': return {
      ...c,
      lookYaw: MathUtils.clamp(c.lookYaw + dx * 0.003, -1.6, 1.6),
      lookPitch: MathUtils.clamp(c.lookPitch + dy * 0.002, -0.5, 0.6),
    }
  }
}

export function zoomBy(view: View, c: Controls, factor: number): Controls {
  if (view.mode === 'seat') return c
  return { ...c, zoom: MathUtils.clamp(c.zoom * factor, 0.8, view.mode === 'stand' ? 4 : 3) }
}
