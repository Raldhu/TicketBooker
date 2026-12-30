import { Color, Group, InstancedMesh, Matrix4, MeshLambertMaterial, Sphere, Vector3 } from 'three'
import type { SeatStatuses } from '../api/seatStatus'
import { SEAT_ABOVE_TREAD, type Stand, type Venue } from '../venue/layout'
import { describeSeat, partGeometry, type LookOptions, type Part } from './seatLooks'

const material = new MeshLambertMaterial()

/** All seats of one stand: one instanced mesh for each part in use. */
class StandSeats {
  readonly group = new Group()
  private readonly meshes = new Map<Part, InstancedMesh>()
  private readonly bounds: Sphere
  private drawn = ''

  constructor(private readonly stand: Stand) {
    this.bounds = new Sphere().setFromPoints(stand.seats.map((s) => new Vector3(...s.position)))
    this.bounds.radius += 2 // people are taller than the points they sit on
  }

  /** Redraws the stand if it looks different from last time; says whether it did. */
  update(statuses: SeatStatuses, selectedSeatId: string | undefined, look: LookOptions): boolean {
    const { stand } = this
    // Comparing this text is far cheaper than redrawing, and most updates touch only one stand.
    const looks = `${look.asMap}${look.detailed}${selectedSeatId}:${stand.seats.map((s) => statuses[s.id]?.[0] ?? '-').join('')}`
    if (looks === this.drawn) return false
    this.drawn = looks

    const { ux, uz } = stand.frame
    const matrix = new Matrix4()
    const color = new Color()
    for (const mesh of this.meshes.values()) mesh.count = 0
    for (const seat of stand.seats) {
      const [x, y, z] = seat.position
      // The seat you're sitting in is shown empty, or you'd be looking out from inside someone's head.
      const status = !look.asMap && seat.id === selectedSeatId ? undefined : statuses[seat.id]
      describeSeat(stand, seat, status, look, (part, partColor, lean = 0) => {
        const mesh = this.meshes.get(part) ?? this.addMesh(part)
        // Columns: along the row, up, away from the pitch, and where the seat's step is.
        matrix.set(
          uz, 0, ux, x - ux * lean,
          0, 1, 0, y - SEAT_ABOVE_TREAD,
          -ux, 0, uz, z - uz * lean,
          0, 0, 0, 1,
        )
        mesh.setMatrixAt(mesh.count, matrix)
        mesh.setColorAt(mesh.count, color.set(partColor))
        mesh.count++
      })
    }
    for (const mesh of this.meshes.values()) {
      mesh.visible = mesh.count > 0
      mesh.instanceMatrix.needsUpdate = true
      if (mesh.instanceColor) mesh.instanceColor.needsUpdate = true
    }
    return true
  }

  private addMesh(part: Part): InstancedMesh {
    const mesh = new InstancedMesh(partGeometry(part), material, this.stand.seats.length)
    mesh.count = 0
    mesh.boundingSphere = this.bounds
    mesh.receiveShadow = true
    this.meshes.set(part, mesh)
    this.group.add(mesh)
    return mesh
  }

  dispose() {
    for (const mesh of this.meshes.values()) mesh.dispose()
  }
}

/** Every seat of a venue, and the people in them. */
export class SeatCrowd {
  readonly group = new Group()
  private readonly stands: { stand: Stand; seats: StandSeats }[]

  constructor(venue: Venue) {
    this.stands = venue.stands.map((stand) => ({ stand, seats: new StandSeats(stand) }))
    this.group.add(...this.stands.map((s) => s.seats.group))
  }

  /** Redraws only the stands that look different; says whether any did. */
  update(statuses: SeatStatuses, selectedSeatId: string | undefined, lookOf: (stand: Stand) => LookOptions): boolean {
    let changed = false
    for (const { stand, seats } of this.stands) changed = seats.update(statuses, selectedSeatId, lookOf(stand)) || changed
    return changed
  }

  dispose() {
    for (const { seats } of this.stands) seats.dispose()
  }
}
