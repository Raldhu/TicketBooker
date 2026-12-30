import { MathUtils, Vector3 } from 'three'
import type { Sport } from '../api/types'
import { rowMax, rowMin, standCenter, type Seat, type Stand } from '../venue/layout'

/** Same camera as the Android app (render/Camera.kt), with room made for wide screens. */
export const FOV_DEGREES = 55
const TAN_HALF_V = Math.tan(MathUtils.degToRad(FOV_DEGREES / 2))
const UP = new Vector3(0, 1, 0)

export interface Pose {
  eye: Vector3
  target: Vector3
}

const fitDistance = (halfExtent: number, aspect: number) => halfExtent / Math.min(TAN_HALF_V, TAN_HALF_V * aspect)

/** The whole ground from above. */
export function overviewPose(aspect: number, yaw: number, zoom: number, extent: number, sport: Sport): Pose {
  // On a tall screen a football ground's narrow side goes across, so it can come closer than an oval.
  // On a wide one its long side does, and the near stands need room at the bottom.
  const halfExtent = aspect < 1 ? extent * (sport === 'FOOTBALL' ? 1.07 : 1.12) : extent * 1.22
  const distance = fitDistance(halfExtent, aspect) / zoom
  // Low enough to see the roofs and the floodlights, high enough to see into every stand.
  const elevation = MathUtils.degToRad(52)
  // On a tall screen, turn a football pitch so its long axis runs up the screen. Ovals stay north up.
  const turn = (aspect < 1 && sport === 'FOOTBALL' ? Math.PI / 2 : 0) + yaw
  // Aiming above the pitch leaves room at the top for the masts.
  const target = new Vector3(0, extent * 0.14, 0)
  return {
    eye: new Vector3(Math.cos(elevation) * Math.sin(turn), Math.sin(elevation), Math.cos(elevation) * Math.cos(turn)).multiplyScalar(distance).add(target),
    target,
  }
}

/** How far the stand view can slide from the stand's middle, each way, in metres. */
export function slideLimit(stand: Stand): number {
  const mid = (stand.rows - 1) / 2
  return Math.max(0, (rowMax(stand, mid) - rowMin(stand, mid)) / 2 - 6)
}

/** One stand, seen from above the pitch. [slide] moves along it: positive is left on screen. */
export function standPose(stand: Stand, aspect: number, zoom: number, slide: number): Pose {
  const { ux, uz } = stand.frame
  const target = new Vector3(...standCenter(stand)).add(new Vector3(uz, 0, -ux).multiplyScalar(slide))
  const halfWidth = ((stand.alongMax - stand.alongMin) / 2) * 1.08
  // Wide screens show plenty of the stand from closer up, which makes seats easier to click.
  const distance = MathUtils.clamp(fitDistance(halfWidth, aspect), 30, aspect < 1 ? 62 : 44) / zoom
  const elevation = MathUtils.degToRad(32)
  const offset = new Vector3(-ux, 0, -uz).multiplyScalar(Math.cos(elevation) * distance).addScaledVector(UP, Math.sin(elevation) * distance)
  return { eye: target.clone().add(offset), target }
}

/** What you'd see sitting in [seat], facing the middle of the field. */
export function seatPose(seat: Seat, lookYaw: number, lookPitch: number): Pose {
  const eye = new Vector3(...seat.position).addScaledVector(UP, 1.2)
  const toPitch = eye.clone().negate()
  const direction = toPitch.clone().applyAxisAngle(UP, lookYaw).addScaledVector(UP, lookPitch * toPitch.length())
  return { eye, target: eye.clone().add(direction) }
}

/**
 * Part of the way from one pose to another, moving like a camera on a crane: the point looked at
 * glides across while the distance, compass direction and tilt around it change steadily.
 */
export function blendPoses(a: Pose, b: Pose, t: number): Pose {
  const target = a.target.clone().lerp(b.target, t)
  const from = a.eye.clone().sub(a.target)
  const to = b.eye.clone().sub(b.target)
  const da = Math.max(from.length(), 1e-3)
  const db = Math.max(to.length(), 1e-3)
  // Log scale, so a big zoom (overview to a seat) feels even all the way.
  const distance = Math.exp(MathUtils.lerp(Math.log(da), Math.log(db), t))
  const pitch = MathUtils.lerp(Math.asin(MathUtils.clamp(from.y / da, -1, 1)), Math.asin(MathUtils.clamp(to.y / db, -1, 1)), t)
  const yawFrom = Math.atan2(from.x, from.z)
  const turn = MathUtils.euclideanModulo(Math.atan2(to.x, to.z) - yawFrom + Math.PI, 2 * Math.PI) - Math.PI // the short way round
  const yaw = yawFrom + turn * t
  const offset = new Vector3(Math.cos(pitch) * Math.sin(yaw), Math.sin(pitch), Math.cos(pitch) * Math.cos(yaw)).multiplyScalar(distance)
  return { eye: target.clone().add(offset), target }
}
