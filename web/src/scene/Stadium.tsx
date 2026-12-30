import { Canvas, useFrame, useLoader, useThree } from '@react-three/fiber'
import { Suspense, useEffect, useLayoutEffect, useMemo, useRef, type PointerEvent, type RefObject } from 'react'
import { BufferGeometry, DoubleSide, Float32BufferAttribute, Mesh, MeshStandardMaterial, NeutralToneMapping, PerspectiveCamera, Vector3, type Object3D } from 'three'
import { GLTFLoader } from 'three/examples/jsm/loaders/GLTFLoader.js'
import type { SeatStatuses } from '../api/seatStatus'
import { sameSection, standCenter, standOutline, venueExtent, type Seat, type Stand, type Venue } from '../venue/layout'
import { blendPoses, FOV_DEGREES, type Pose } from './camera'
import { drag, initialControls, poseFor, zoomBy, type Controls } from './controls'
import { pickSeat, pickStand } from './picking'
import { Glow } from './Glow'
import { SeatCrowd } from './SeatCrowd'
import type { View } from './view'

const FLIGHT_MS = 1100
/** A press that moves less than this is a click, not a drag. */
const CLICK_SLOP_PX = 6

/** What the pointer handlers and the render loop share. Kept out of React state: it changes every frame. */
interface Rig {
  controls: Controls
  /** Where the camera is now. */
  pose?: Pose
  flight?: { from: Pose; startedAt: number }
  camera?: PerspectiveCamera
  redraw: () => void
}

interface Props {
  venue: Venue
  view: View
  statuses: SeatStatuses
  highlightedStandId: string | undefined
  /** The mouse is over a stand (or none). */
  onHoverStand: (stand: Stand | undefined) => void
  /** [touch]: tapped with a finger, which can't hover first. */
  onPickStand: (stand: Stand | undefined, touch: boolean) => void
  onPickSeat: (seat: Seat) => void
}

/** The stadium in 3D. Drag, pinch, scroll or use the arrow keys to move; click to choose. */
export function Stadium(props: Props) {
  const { venue, view, onHoverStand, onPickStand, onPickSeat } = props
  const rig = useRef<Rig>({ controls: initialControls(), redraw: () => {} })
  const labels = useRef<HTMLDivElement>(null)
  const pointers = useRef(new Map<number, { x: number; y: number }>())
  const travelled = useRef(0)

  const apply = (controls: Controls) => {
    rig.current.controls = controls
    rig.current.redraw()
  }
  const metresPerPixel = (height: number) => {
    const { pose } = rig.current
    return pose ? (pose.eye.distanceTo(pose.target) * 2 * Math.tan((FOV_DEGREES * Math.PI) / 360)) / height : 0
  }
  const locate = (e: PointerEvent<HTMLElement>) => {
    const box = e.currentTarget.getBoundingClientRect()
    return { point: { x: e.clientX - box.left, y: e.clientY - box.top }, size: { width: box.width, height: box.height } }
  }

  function onPointerDown(e: PointerEvent<HTMLElement>) {
    if (e.button !== 0) return
    e.currentTarget.setPointerCapture(e.pointerId)
    if (pointers.current.size === 0) travelled.current = 0
    pointers.current.set(e.pointerId, { x: e.clientX, y: e.clientY })
  }

  function onPointerMove(e: PointerEvent<HTMLElement>) {
    const last = pointers.current.get(e.pointerId)
    if (!last) {
      const { camera } = rig.current
      if (e.pointerType === 'touch' || view.mode !== 'overview' || !camera) return
      const { point, size } = locate(e)
      return onHoverStand(pickStand(camera, venue, point, size))
    }
    const now = { x: e.clientX, y: e.clientY }
    const [dx, dy] = [now.x - last.x, now.y - last.y]
    travelled.current += Math.hypot(dx, dy)
    const others = [...pointers.current].filter(([id]) => id !== e.pointerId).map(([, p]) => p)
    pointers.current.set(e.pointerId, now)
    const other = others[0]
    if (other) {
      const before = Math.hypot(last.x - other.x, last.y - other.y)
      const after = Math.hypot(now.x - other.x, now.y - other.y)
      return apply(zoomBy(view, rig.current.controls, after / Math.max(before, 1)))
    }
    if (travelled.current > CLICK_SLOP_PX) apply(drag(view, rig.current.controls, dx, dy, metresPerPixel(e.currentTarget.clientHeight)))
  }

  function onPointerUp(e: PointerEvent<HTMLElement>) {
    if (!pointers.current.delete(e.pointerId) || pointers.current.size > 0 || travelled.current > CLICK_SLOP_PX) return
    const { camera, flight } = rig.current
    if (!camera || flight) return // things under the pointer are still moving
    const { point, size } = locate(e)
    if (view.mode === 'overview') onPickStand(pickStand(camera, venue, point, size), e.pointerType === 'touch')
    if (view.mode === 'stand') {
      const seat = pickSeat(camera, view.stand, point, size)
      if (seat) onPickSeat(seat)
    }
  }

  return (
    <div
      className="absolute inset-0 cursor-grab touch-none outline-none select-none focus-visible:ring-2 focus-visible:ring-electric focus-visible:ring-inset active:cursor-grabbing"
      tabIndex={0}
      role="application"
      aria-label={`3D view of ${venue.name}. Use the arrow keys to move, and plus and minus to zoom.`}
      onPointerDown={onPointerDown}
      onPointerMove={onPointerMove}
      onPointerUp={onPointerUp}
      onPointerCancel={(e) => pointers.current.delete(e.pointerId)}
      // Lifting a finger also counts as leaving, but the stand it tapped should stay chosen.
      onPointerLeave={(e) => e.pointerType !== 'touch' && view.mode === 'overview' && onHoverStand(undefined)}
      onWheel={(e) => apply(zoomBy(view, rig.current.controls, Math.exp(-e.deltaY * 0.0015)))}
      onKeyDown={(e) => {
        const step = { ArrowLeft: [60, 0], ArrowRight: [-60, 0], ArrowUp: [0, 60], ArrowDown: [0, -60] }[e.key]
        const zoom = { '+': 1.2, '=': 1.2, '-': 1 / 1.2 }[e.key]
        if (!step && !zoom) return
        e.preventDefault()
        if (step) apply(drag(view, rig.current.controls, step[0]!, step[1]!, metresPerPixel(e.currentTarget.clientHeight)))
        if (zoom) apply(zoomBy(view, rig.current.controls, zoom))
      }}
    >
      {/* "demand": draws only when something changed, so an idle page doesn't drain the battery. */}
      <Canvas
        frameloop="demand"
        shadows="percentage"
        dpr={[1, 1.5]} // sharper costs integrated graphics half their frames, and edges are smoothed anyway
        camera={{ fov: FOV_DEGREES, near: 0.3, far: 2000 }}
        gl={{ toneMapping: NeutralToneMapping }}
      >
        <color attach="background" args={[SKY]} />
        <CameraRig rig={rig} labels={labels} venue={venue} view={view} />
        <Suspense>
          <Model venue={venue} view={view} />
          <Crowd {...props} />
        </Suspense>
        <Lights venue={venue} />
        {/* None where you choose a seat: yellow light on a booked (red) seat makes it look held (orange). */}
        <Glow strength={view.mode === 'stand' ? 0 : 0.3} />
        <Highlight stand={view.mode === 'overview' ? venue.standsById.get(props.highlightedStandId ?? '') : undefined} />
      </Canvas>
      {/* Decoration for the eye; the panel lists the same prices as buttons. */}
      <div ref={labels} aria-hidden className="pointer-events-none absolute inset-0 overflow-hidden">
        {venue.stands.map((s) => (
          <span
            key={s.id}
            style={{ visibility: 'hidden' }}
            className={`absolute top-0 left-0 rounded-full px-2 py-0.5 text-xs font-extrabold ${s.id === props.highlightedStandId ? 'z-10 bg-gold text-night' : 'bg-night/90 text-gold'}`}
          >
            €{s.price}
          </span>
        ))}
      </div>
    </div>
  )
}

const easeInOut = (t: number) => (t < 0.5 ? 4 * t ** 3 : 1 - (2 - 2 * t) ** 3 / 2)

/** Flies between views, follows the controls, and keeps the price labels over their stands. */
function CameraRig({ rig, labels, venue, view }: { rig: RefObject<Rig>; labels: RefObject<HTMLDivElement | null>; venue: Venue; view: View }) {
  const invalidate = useThree((state) => state.invalidate)
  const labelPoints = useMemo(() => venue.stands.map((s) => new Vector3(...standCenter(s)).add(new Vector3(0, 1.5, 0))), [venue])

  useLayoutEffect(() => {
    rig.current.redraw = invalidate
  }, [rig, invalidate])

  const viewKey = view.mode === 'overview' ? '' : view.mode === 'stand' ? view.stand.id : view.seat.id
  useLayoutEffect(() => {
    const r = rig.current
    r.controls = initialControls()
    const still = matchMedia('(prefers-reduced-motion: reduce)').matches
    r.flight = r.pose && !still ? { from: r.pose, startedAt: performance.now() } : undefined
    invalidate()
  }, [rig, invalidate, viewKey])

  useFrame(({ camera, size }) => {
    if (!(camera instanceof PerspectiveCamera)) return
    const r = rig.current
    let pose = poseFor(venue, view, r.controls, size.width / size.height)
    if (r.flight) {
      const t = (performance.now() - r.flight.startedAt) / FLIGHT_MS
      if (t < 1) {
        pose = blendPoses(r.flight.from, pose, easeInOut(Math.max(t, 0)))
      } else {
        r.flight = undefined
      }
      invalidate()
    }
    camera.position.copy(pose.eye)
    camera.lookAt(pose.target)
    camera.updateMatrixWorld()
    r.pose = pose
    r.camera = camera
    if (labels.current) placeLabels(labels.current, labelPoints, camera, size, view.mode === 'overview' && !r.flight)
  })
  return null
}

/** A ring of blocks has more labels than fit: where two would overlap and say the same price, one is enough. */
function placeLabels(container: HTMLElement, points: Vector3[], camera: PerspectiveCamera, size: { width: number; height: number }, visible: boolean) {
  const placed: { x: number; y: number; text: string }[] = []
  const p = new Vector3()
  for (const [i, point] of points.entries()) {
    const label = container.children[i] as HTMLElement
    p.copy(point).project(camera)
    const x = ((p.x + 1) / 2) * size.width
    const y = ((1 - p.y) / 2) * size.height
    const text = label.textContent
    const hidden = !visible || placed.some((o) => o.text === text && Math.abs(o.x - x) < 46 && Math.abs(o.y - y) < 24)
    label.style.visibility = hidden ? 'hidden' : 'visible'
    if (hidden) continue
    label.style.transform = `translate(${x}px, ${y}px) translate(-50%, -50%)`
    placed.push({ x, y, text })
  }
}

/** How bright the LED boards and the floodlight lamps look, where 1 is white. */
const MAX_EMISSIVE = 2.6
const LAMP_EMISSIVE = 9

/** The building itself: a .glb the server generates from the same layout as the seats. */
function Model({ venue, view }: { venue: Venue; view: View }) {
  const { scene } = useLoader(GLTFLoader, `/venues/${encodeURIComponent(venue.id)}/model.glb`)
  const gl = useThree((state) => state.gl)
  const invalidate = useThree((state) => state.invalidate)

  const roofs = useMemo(() => {
    let solid: MeshStandardMaterial | undefined
    scene.traverse((node: Object3D) => {
      if (node instanceof Mesh && node.material.name === 'roof_membrane') solid = node.material
    })
    if (!solid) return undefined
    const glass = solid.clone()
    Object.assign(glass, { transparent: true, opacity: 0.16, depthWrite: false })
    glass.color.set('#9DBDF0')
    return { solid, glass }
  }, [scene])

  useLayoutEffect(() => {
    /** Roofs over seats you're choosing from turn to glass: the stadium keeps its roof, and you see the seats. */
    const isOverSeatMap = (roof: string) => {
      if (view.mode === 'overview') return true
      const stand = venue.standsById.get(roof)
      return view.mode === 'stand' && !!stand && sameSection(stand, view.stand)
    }
    scene.traverse((node: Object3D) => {
      if (!(node instanceof Mesh)) return
      node.castShadow = node.receiveShadow = true
      // The model's lights are as strong as real ones, for the app's camera exposure. Here they'd all burn out to white.
      const { material } = node
      if (material instanceof MeshStandardMaterial && material.emissiveIntensity > MAX_EMISSIVE) material.emissiveIntensity = material.emissiveIntensity > 20 ? LAMP_EMISSIVE : MAX_EMISSIVE
    })
    for (const node of scene.children.flatMap((c) => [c, ...c.children])) {
      // The loader strips ":" from names, but keeps the original here.
      const name = String(node.userData.name ?? '')
      if (!roofs || !name.startsWith('roof:')) continue
      const glass = isOverSeatMap(name.slice('roof:'.length))
      node.traverse((part: Object3D) => {
        if (!(part instanceof Mesh)) return
        if (part.material === roofs.solid || part.material === roofs.glass) part.material = glass ? roofs.glass : roofs.solid
        part.castShadow = !glass
      })
    }
    // Nothing that casts a shadow moves, so the shadows are only drawn again when a roof changes.
    gl.shadowMap.autoUpdate = false
    gl.shadowMap.needsUpdate = true
    invalidate()
  }, [scene, roofs, venue, view, gl, invalidate])

  return <primitive object={scene} />
}

function Crowd({ venue, view, statuses }: Props) {
  const invalidate = useThree((state) => state.invalidate)
  const crowd = useMemo(() => new SeatCrowd(venue), [venue])
  useEffect(() => () => crowd.dispose(), [crowd])

  useLayoutEffect(() => {
    const changed = crowd.update(statuses, view.mode === 'seat' ? view.seat.id : undefined, (stand) => ({
      // Seat map colours where you're choosing; people and empty seats where you're looking.
      asMap: view.mode === 'overview' || (view.mode === 'stand' && view.stand.id === stand.id),
      detailed: view.mode !== 'overview' && sameSection(stand, view.stand),
    }))
    if (changed) invalidate()
  }, [crowd, statuses, view, invalidate])

  return <primitive object={crowd.group} />
}

const MAST_HEIGHT = 62
const SKY = '#050914'

/**
 * Moonlight for shape and shadows, and a floodlight on each mast, where StadiumModelBuilder puts them.
 * Their light fades more slowly than real light (decay 1, not 2), or it would burn out the seats beside the masts.
 */
function Lights({ venue }: { venue: Venue }) {
  const extent = venueExtent(venue)
  const scale = Math.max(1, extent / 79.5)
  const masts: [number, number][] = venue.field.sport === 'FOOTBALL'
    ? [[86.5, 64], [-86.5, 64], [86.5, -64], [-86.5, -64]]
    : [45, 135, 225, 315].map((deg) => [Math.sin((deg * Math.PI) / 180) * (extent + 14), -Math.cos((deg * Math.PI) / 180) * (extent + 14)])
  return (
    <>
      <fog attach="fog" args={[SKY, 200 * scale, 900 * scale]} />
      <hemisphereLight args={['#C6D4FF', '#2A3450', 1.2]} />
      <directionalLight
        position={[-0.35 * 200 * scale, 0.8 * 200 * scale, 0.45 * 200 * scale]}
        intensity={1.1}
        color="#BFD0FF"
        castShadow
        shadow-mapSize={[2048, 2048]}
        shadow-bias={-0.0006}
        shadow-normalBias={0.15}
        shadow-camera-left={-extent * 1.2}
        shadow-camera-right={extent * 1.2}
        shadow-camera-top={extent * 1.2}
        shadow-camera-bottom={-extent * 1.2}
        shadow-camera-near={1}
        shadow-camera-far={500 * scale}
      />
      {masts.map(([x, z]) => (
        <spotLight key={`${x},${z}`} position={[x, MAST_HEIGHT, z]} intensity={190 * scale} decay={1} color="#FFE9BF" angle={0.75} penumbra={0.55} />
      ))}
    </>
  )
}

/** Lights up the stand you're pointing at. */
function Highlight({ stand }: { stand: Stand | undefined }) {
  const geometry = useMemo(() => {
    if (!stand) return undefined
    const [a, b, c, d] = standOutline(stand)
    return new BufferGeometry().setAttribute('position', new Float32BufferAttribute([a, b, c, a, c, d].flat(), 3))
  }, [stand])
  useEffect(() => () => geometry?.dispose(), [geometry])
  if (!geometry) return null
  return (
    <mesh geometry={geometry} renderOrder={1}>
      <meshBasicMaterial color="white" transparent opacity={0.35} side={DoubleSide} depthTest={false} toneMapped={false} />
    </mesh>
  )
}
