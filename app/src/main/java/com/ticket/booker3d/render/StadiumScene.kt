package com.ticket.booker3d.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import com.ticket.booker3d.geometry.BowlGeometry
import com.ticket.booker3d.geometry.Vec3
import com.ticket.booker3d.model.Venue
import com.ticket.booker3d.model3d.StadiumModelBuilder
import com.google.android.filament.Colors
import com.google.android.filament.LightManager
import com.google.android.filament.Skybox
import com.google.android.filament.View
import io.github.sceneview.Scene
import io.github.sceneview.SurfaceType
import io.github.sceneview.createEnvironment
import io.github.sceneview.createView
import io.github.sceneview.loaders.ModelLoader
import io.github.sceneview.math.Direction
import io.github.sceneview.math.Position
import io.github.sceneview.math.Scale
import io.github.sceneview.model.ModelInstance
import io.github.sceneview.rememberCameraNode
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberEnvironment
import io.github.sceneview.rememberEnvironmentLoader
import io.github.sceneview.rememberModelLoader
import io.github.sceneview.rememberView
import java.nio.ByteBuffer
import kotlin.math.tan

/** Filament lens focal length (35 mm film, 24 mm tall) giving the same vertical FOV as [Camera]. */
private val FOCAL_LENGTH_MM = 12.0 / tan(Math.toRadians(FOV_DEG / 2.0))

// Lighting is in "exposure 1" units (camera exposure fixed at 1.0), so intensities read as
// plain multipliers: 1.0 lux of light on a white surface shows as roughly white.
private const val MOON_LUX = 0.9f
private const val IBL_INTENSITY = 0.35f
private const val FLOODLIGHT_CANDELA = 9_000f
private val NIGHT_SKY = floatArrayOf(0.006f, 0.011f, 0.03f, 1f)

/** Explicit unit scale (a named `Scale(x = 1f)` would leave y and z at 0). */
private val ONE = Scale(1f, 1f, 1f)

private fun ByteArray.toDirectBuffer(): ByteBuffer =
    ByteBuffer.allocateDirect(size).put(this).also { it.flip() }

private fun ModelLoader.load(bytes: ByteArray): ModelInstance = createModelInstance(bytes.toDirectBuffer())

/**
 * The venue rendered by SceneView (Filament): the static stadium model plus one seat model per
 * stand. The camera is fully driven by [pose], so all the 2D picking math stays valid.
 */
@Composable
fun StadiumScene(
    venue: Venue,
    venueModel: ByteArray,
    seatModels: Map<String, ByteArray>,
    pose: CameraPose,
    hiddenRoofStandIds: Set<String>,
    modifier: Modifier = Modifier,
) {
    val engine = rememberEngine()
    val modelLoader = rememberModelLoader(engine)
    val environmentLoader = rememberEnvironmentLoader(engine)
    val currentPose by rememberUpdatedState(pose)

    // Bigger grounds are seen from further away: keep the haze and floodlights in proportion.
    val size = remember(venue) { (BowlGeometry.extent(venue) / 79.5f).coerceAtLeast(1f) }

    val view = rememberView(engine) {
        createView(engine).apply {
            setShadowingEnabled(true)
            setShadowType(View.ShadowType.PCF)
            multiSampleAntiAliasingOptions = multiSampleAntiAliasingOptions.apply { enabled = true; sampleCount = 4 }
            bloomOptions = bloomOptions.apply { enabled = true; strength = 0.12f; threshold = true }
            fogOptions = fogOptions.apply {
                enabled = true
                distance = 140f * size
                density = 0.0025f / size
                maximumOpacity = 0.85f
                heightFalloff = 0.012f
                color = Colors.toLinear(Colors.RgbType.SRGB, floatArrayOf(0.09f, 0.13f, 0.22f))
            }
        }
    }
    val environment = rememberEnvironment(environmentLoader) {
        createEnvironment(environmentLoader, isOpaque = true).let { base ->
            base.indirectLight?.intensity = IBL_INTENSITY
            base.copy(skybox = Skybox.Builder().color(NIGHT_SKY).build(engine))
        }
    }
    val cameraNode = rememberCameraNode(engine) {
        focalLength = FOCAL_LENGTH_MM
        near = NEAR
        far = 2_000f
        setExposure(1f)
    }

    val stadium = remember(venueModel) { modelLoader.load(venueModel) }
    DisposableEffect(stadium) { onDispose { modelLoader.destroyModel(stadium.asset) } }

    // Hide the roof over the stand being browsed (it can cut across the view from the pitch).
    LaunchedEffect(stadium, hiddenRoofStandIds) {
        val rm = engine.renderableManager
        venue.stands.filter { it.tier == 1 }.forEach { stand ->
            val entity = stadium.asset.getFirstEntityByName("roof:${stand.id}")
            if (entity != 0 && rm.hasComponent(entity)) {
                val instance = rm.getInstance(entity)
                rm.setLayerMask(instance, 0xFF, if (stand.id in hiddenRoofStandIds) 0x00 else 0xFF)
            }
        }
    }

    Scene(
        modifier = modifier,
        // TextureView composes like a normal view; a SurfaceView would sit behind the window, hidden by app backgrounds.
        surfaceType = SurfaceType.TextureSurface,
        engine = engine,
        modelLoader = modelLoader,
        environmentLoader = environmentLoader,
        view = view,
        environment = environment,
        cameraNode = cameraNode,
        cameraManipulator = null,
        onGestureListener = null,
        // A low, cool "moonlight" so shapes read; the floodlights do the real work.
        mainLightNode = null,
        onFrame = {
            val p = currentPose
            cameraNode.worldPosition = Position(p.eye.x, p.eye.y, p.eye.z)
            cameraNode.lookAt(Position(p.target.x, p.target.y, p.target.z))
        },
    ) {
        LightNode(
            type = LightManager.Type.DIRECTIONAL,
            intensity = MOON_LUX,
            direction = Direction(0.35f, -0.8f, -0.45f),
            apply = {
                color(0.75f, 0.82f, 1f)
                castShadows(true)
                shadowOptions(LightManager.ShadowOptions().apply { mapSize = 2048; shadowCascades = 3 })
            },
        )
        // Four floodlight banks aimed at the pitch.
        StadiumModelBuilder.mastBases(venue).forEach { base ->
            val top = base.copy(y = StadiumModelBuilder.MAST_HEIGHT)
            val aim = (Vec3.ZERO - top).normalized()
            LightNode(
                type = LightManager.Type.SPOT,
                intensity = FLOODLIGHT_CANDELA * size * size,
                direction = Direction(aim.x, aim.y, aim.z),
                position = Position(top.x, top.y, top.z),
                apply = {
                    color(1f, 0.96f, 0.86f)
                    falloff(260f * size)
                    spotLightCone(0.35f, 0.75f)
                },
            )
        }

        ModelNode(
            modelInstance = stadium,
            scale = ONE,
            apply = { isShadowCaster = true; isShadowReceiver = true },
        )
        seatModels.forEach { (chunkId, bytes) ->
            key(chunkId, bytes) {
                val seats = remember(bytes) { modelLoader.load(bytes) }
                DisposableEffect(seats) { onDispose { modelLoader.destroyModel(seats.asset) } }
                ModelNode(modelInstance = seats, scale = ONE, apply = { isShadowReceiver = true })
            }
        }
    }
}
