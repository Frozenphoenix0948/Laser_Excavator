package de.balto.laserexcavator.block.renderer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/**
 * The frustrum defines what area is inside of a players current view.
 * It is then used for rendering to cull objects that should not be shown.
 * Updates when the players view changes and caches parts that are not needed to
 * be recalculated.
 */

final class ExcavatorViewFrustum {
    private static Frustum cached;
    private static Vec3 lastPosition;
    private static final Quaternionf lastRotation = new Quaternionf();

    private static float lastFov = Float.NaN;
    private static int lastWidth, lastHeight;
    private static float verticalScale, horizontalScale;

    static Frustum current(CameraRenderState camera) {
        return current(camera.pos, camera.orientation, camera.projectionMatrix);
    }

    static Frustum current(Camera camera) {
        return current(camera.position(), camera.rotation(), Minecraft.getInstance().gameRenderer.getGameRenderState().levelRenderState.cameraRenderState.projectionMatrix);
    }

    private static Frustum current(Vec3 position, Quaternionf orientation, Matrix4f cameraProjection) {
        Minecraft minecraft = Minecraft.getInstance();

        float fov = minecraft.options.fov().get();
        int width = minecraft.getWindow().getWidth();
        int height = minecraft.getWindow().getHeight();

        boolean fovChanged = lastFov != fov;
        boolean sizeChanged = width != lastWidth || height != lastHeight;
        boolean rotationChanged = !orientation.equals(lastRotation);

        if (fovChanged) {
            verticalScale = 1.0F / (float) Math.tan(Math.toRadians(fov) * 0.5D);
        }

        if (fovChanged || sizeChanged) {
            horizontalScale = verticalScale * height / width;
        }

        boolean rebuild = cached == null || rotationChanged || fovChanged || sizeChanged;

        if (rebuild) {
            Matrix4f view = new Matrix4f().rotation(new Quaternionf(orientation).conjugate());

            Matrix4f projection = new Matrix4f(cameraProjection);
            projection.m00(horizontalScale).m11(verticalScale);

            cached = new Frustum(view, projection);

            lastRotation.set(orientation);
            lastFov = fov;
            lastWidth = width;
            lastHeight = height;
        }

        if (rebuild || !position.equals(lastPosition)) {
            cached.prepare(position.x, position.y, position.z);
            lastPosition = position;
        }

        return cached;
    }

    private ExcavatorViewFrustum() {}
}
