package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** How high above the ground the parts of a creeper come to rest. */
class DebrisTest {
    /** A creeper's body: 8 wide, 12 high and 4 deep. */
    private static final Vector3f BODY = new Vector3f(0.25F, 0.375F, 0.125F);

    @Test
    void aLongPieceRestsAsHighAsItIsTurned() {
        assertEquals(BODY.y, Debris.halfHeight(new Quaternionf(), BODY), 1.0E-4);
        assertEquals(BODY.z, Debris.halfHeight(new Quaternionf().rotationX((float) Math.PI / 2.0F), BODY), 1.0E-4);
        assertEquals(BODY.x, Debris.halfHeight(new Quaternionf().rotationZ((float) Math.PI / 2.0F), BODY), 1.0E-4);
    }

    @Test
    void aCubeRestsTheSameHoweverItIsTurned() {
        assertEquals(0.25, Debris.halfHeight(new Quaternionf().rotationXYZ(0.7F, 1.9F, 2.6F), new Vector3f(0.25F)), 1.0E-4);
    }
}
