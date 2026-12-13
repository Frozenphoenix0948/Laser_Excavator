package de.balto.laserexcavator.block.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Vector3f;

final class ExcavatorLineGeometry {
    private final PoseStack.Pose pose;
    private final VertexConsumer consumer;
    private final float xNx, xNy, xNz;
    private final float yNx, yNy, yNz;
    private final float zNx, zNy, zNz;

    ExcavatorLineGeometry(PoseStack.Pose pose, VertexConsumer consumer) {
        this.pose = pose;
        this.consumer = consumer;
        Vector3f scratch = new Vector3f();
        pose.transformNormal(1.0F, 0.0F, 0.0F, scratch);
        xNx = scratch.x(); xNy = scratch.y(); xNz = scratch.z();
        pose.transformNormal(0.0F, 1.0F, 0.0F, scratch);
        yNx = scratch.x(); yNy = scratch.y(); yNz = scratch.z();
        pose.transformNormal(0.0F, 0.0F, 1.0F, scratch);
        zNx = scratch.x(); zNy = scratch.y(); zNz = scratch.z();
    }

    void lineX(float minX, float maxX, float y, float z,
               int red, int green, int blue, int alpha) {
        vertex(minX, y, z, red, green, blue, alpha, xNx, xNy, xNz);
        vertex(maxX, y, z, red, green, blue, alpha, xNx, xNy, xNz);
    }

    void lineY(float x, float minY, float maxY, float z,
               int red, int green, int blue, int alpha) {
        vertex(x, minY, z, red, green, blue, alpha, yNx, yNy, yNz);
        vertex(x, maxY, z, red, green, blue, alpha, yNx, yNy, yNz);
    }

    void lineZ(float x, float y, float minZ, float maxZ,
               int red, int green, int blue, int alpha) {
        vertex(x, y, minZ, red, green, blue, alpha, zNx, zNy, zNz);
        vertex(x, y, maxZ, red, green, blue, alpha, zNx, zNy, zNz);
    }

    private void vertex(float x, float y, float z,
                        int red, int green, int blue, int alpha,
                        float normalX, float normalY, float normalZ) {
        consumer.addVertex(pose, x, y, z)
                .setColor(red, green, blue, alpha)
                .setNormal(normalX, normalY, normalZ)
                .setLineWidth(1.0F);
    }
}
