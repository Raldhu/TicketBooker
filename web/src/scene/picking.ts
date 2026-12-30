import { Raycaster, Vector2, Vector3, type PerspectiveCamera } from 'three'
import { standOutline, type Seat, type Stand, type Venue } from '../venue/layout'

interface ScreenPoint {
  x: number
  y: number
}
interface ScreenSize {
  width: number
  height: number
}

/** Small, far-away seats still get a finger-sized target; the nearest seat within it wins. */
const MIN_RADIUS_PX = 24

/** The nearest stand whose seating is under [p]. */
export function pickStand(camera: PerspectiveCamera, venue: Venue, p: ScreenPoint, size: ScreenSize): Stand | undefined {
  const raycaster = new Raycaster()
  raycaster.setFromCamera(new Vector2((p.x / size.width) * 2 - 1, 1 - (p.y / size.height) * 2), camera)
  const hit = new Vector3()
  let best: Stand | undefined
  let bestDistance = Infinity
  for (const stand of venue.stands) {
    const [a, b, c, d] = standOutline(stand).map((q) => new Vector3(...q)) as [Vector3, Vector3, Vector3, Vector3]
    if (!raycaster.ray.intersectTriangle(a, b, c, false, hit) && !raycaster.ray.intersectTriangle(a, c, d, false, hit)) continue
    const distance = hit.distanceTo(raycaster.ray.origin)
    if (distance < bestDistance) [best, bestDistance] = [stand, distance]
  }
  return best
}

/** The seat of [stand] nearest to [p] on screen. */
export function pickSeat(camera: PerspectiveCamera, stand: Stand, p: ScreenPoint, size: ScreenSize): Seat | undefined {
  const v = new Vector3()
  const focal = size.height / 2 / Math.tan((camera.fov * Math.PI) / 360)
  let best: Seat | undefined
  let bestDistance = Infinity
  for (const seat of stand.seats) {
    const [x, y, z] = seat.position
    v.set(x, y + 0.2, z).applyMatrix4(camera.matrixWorldInverse)
    const depth = -v.z
    if (depth < camera.near) continue
    const distance = Math.hypot(size.width / 2 + (v.x / depth) * focal - p.x, size.height / 2 - (v.y / depth) * focal - p.y)
    if (distance < Math.max(MIN_RADIUS_PX, (0.5 * focal) / depth) && distance < bestDistance) [best, bestDistance] = [seat, distance]
  }
  return best
}
