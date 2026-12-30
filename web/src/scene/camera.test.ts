import { PerspectiveCamera, Vector3 } from 'three'
import { describe, expect, it } from 'vitest'
import type { VenueDto } from '../api/types'
import fixture from '../venue/__fixtures__/seats.json'
import { buildVenue, standCenter, standOutline, venueExtent } from '../venue/layout'
import { blendPoses, FOV_DEGREES, overviewPose, seatPose, slideLimit, standPose, type Pose } from './camera'
import { pickSeat, pickStand } from './picking'

const venue = buildVenue(fixture[0]!.venue as unknown as VenueDto)
const stand = venue.standsById.get('opp-lower')!
const size = { width: 1200, height: 800 }

function cameraAt(pose: Pose) {
  const camera = new PerspectiveCamera(FOV_DEGREES, size.width / size.height, 0.3, 2000)
  camera.position.copy(pose.eye)
  camera.lookAt(pose.target)
  camera.updateMatrixWorld()
  return camera
}
function onScreen(camera: PerspectiveCamera, p: readonly [number, number, number]) {
  const v = new Vector3(...p).project(camera)
  return { x: ((v.x + 1) / 2) * size.width, y: ((1 - v.y) / 2) * size.height }
}

describe('camera', () => {
  it('blends from the first pose to the second', () => {
    const a = overviewPose(1.5, 0, 1, 80, 'FOOTBALL')
    const b = seatPose(stand.seats[700]!, 0, 0)
    expect(blendPoses(a, b, 0).eye.distanceTo(a.eye)).toBeLessThan(1e-6)
    expect(blendPoses(a, b, 1).eye.distanceTo(b.eye)).toBeLessThan(1e-6)
  })

  it('sits in the seat and looks at the pitch', () => {
    const seat = stand.seats[700]!
    const { eye, target } = seatPose(seat, 0, 0)
    expect(eye.y - seat.position[1]).toBeCloseTo(1.2)
    expect(target.length()).toBeLessThan(1e-6)
  })

  it('reveals more of the left when sliding by a positive amount', () => {
    const p = standCenter(stand)
    const before = onScreen(cameraAt(standPose(stand, 1.5, 1, 0)), p)
    const after = onScreen(cameraAt(standPose(stand, 1.5, 1, 10)), p)
    expect(after.x).toBeGreaterThan(before.x)
    expect(slideLimit(stand)).toBeGreaterThan(20)
  })
})

describe('overview', () => {
  const venues = fixture.map((v) => buildVenue(v.venue as unknown as VenueDto))
  // A phone, a square window, a laptop with the panel beside the stadium, and a wide monitor.
  it.each([0.77, 1, 1.14, 1.5, 2.1])('shows every stand in full when the view is %f times as wide as tall', (aspect) => {
    for (const v of venues) {
      const pose = overviewPose(aspect, 0, 1, venueExtent(v), v.field.sport)
      const camera = new PerspectiveCamera(FOV_DEGREES, aspect, 0.3, 2000)
      camera.position.copy(pose.eye)
      camera.lookAt(pose.target)
      camera.updateMatrixWorld()
      for (const s of v.stands) for (const corner of standOutline(s)) {
        const p = new Vector3(...corner).project(camera)
        expect(Math.max(Math.abs(p.x), Math.abs(p.y)), `${v.id} ${s.id}`).toBeLessThan(1)
      }
    }
  })
})

describe('picking', () => {
  it('finds the seat under the pointer', () => {
    const camera = cameraAt(standPose(stand, 1.5, 1, 0))
    for (const seat of stand.seats.filter((s) => s.number > 40 && s.number < 60)) {
      expect(pickSeat(camera, stand, onScreen(camera, seat.position), size)?.id).toBe(seat.id)
    }
  })

  it('finds no seat far from any', () => {
    expect(pickSeat(cameraAt(standPose(stand, 1.5, 1, 0)), stand, { x: 600, y: 10 }, size)).toBeUndefined()
  })

  it('finds each stand from above, and none on the pitch', () => {
    const camera = cameraAt(overviewPose(1.5, 0, 1, 80, 'FOOTBALL'))
    for (const s of venue.stands) expect(pickStand(camera, venue, onScreen(camera, standCenter(s)), size)?.id).toBe(s.id)
    expect(pickStand(camera, venue, { x: 600, y: 400 }, size)).toBeUndefined()
  })
})
