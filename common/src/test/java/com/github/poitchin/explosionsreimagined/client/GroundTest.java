package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** What the dust of a blast is made of. */
class GroundTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static int dust(Block block) {
        return Ground.dust(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, block.defaultBlockState());
    }

    @Test
    void grassBreaksUpIntoDirt() {
        int dirt = Blocks.DIRT.defaultMapColor().col;
        for (Block block : new Block[] {Blocks.DIRT, Blocks.GRASS_BLOCK, Blocks.PODZOL, Blocks.MYCELIUM}) {
            assertEquals(dirt, dust(block), block.toString());
        }
    }

    @Test
    void otherBlocksKeepTheirColour() {
        for (Block block : new Block[] {Blocks.SAND, Blocks.STONE, Blocks.MOSS_BLOCK, Blocks.SNOW_BLOCK}) {
            assertEquals(block.defaultMapColor().col, dust(block), block.toString());
        }
    }
}
