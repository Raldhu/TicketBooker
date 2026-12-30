import { useFrame, useThree } from '@react-three/fiber'
import { useEffect, useLayoutEffect, useMemo } from 'react'
import { HalfFloatType, Vector2, WebGLRenderTarget } from 'three'
import { EffectComposer } from 'three/examples/jsm/postprocessing/EffectComposer.js'
import { OutputPass } from 'three/examples/jsm/postprocessing/OutputPass.js'
import { RenderPass } from 'three/examples/jsm/postprocessing/RenderPass.js'
import { UnrealBloomPass } from 'three/examples/jsm/postprocessing/UnrealBloomPass.js'

/** Brighter than white before tone mapping: only the lamps, the LED ribbon and the boards are. */
const THRESHOLD = 1.2

/** Draws the scene with light spilling from what's very bright, as the Android app does. */
export function Glow({ strength }: { strength: number }) {
  const { gl, scene, camera, size, invalidate, viewport: { dpr } } = useThree()
  const { composer, bloom } = useMemo(() => {
    // Half floats keep brightness above white; the samples smooth edges, which the canvas no longer does.
    const composer = new EffectComposer(gl, new WebGLRenderTarget(1, 1, { type: HalfFloatType, samples: 4 }))
    composer.addPass(new RenderPass(scene, camera))
    const bloom = new UnrealBloomPass(new Vector2(1, 1), 0, 0.35, THRESHOLD)
    composer.addPass(bloom)
    composer.addPass(new OutputPass())
    return { composer, bloom }
  }, [gl, scene, camera])
  useEffect(() => () => {
    for (const pass of composer.passes) pass.dispose()
    composer.dispose()
  }, [composer])
  useEffect(() => {
    composer.setPixelRatio(dpr)
    composer.setSize(size.width, size.height)
  }, [composer, size, dpr])
  useLayoutEffect(() => {
    bloom.strength = strength
    invalidate()
  }, [bloom, strength, invalidate])
  useFrame(() => composer.render(), 1) // above 0: this draws, instead of React Three Fiber
  return null
}
