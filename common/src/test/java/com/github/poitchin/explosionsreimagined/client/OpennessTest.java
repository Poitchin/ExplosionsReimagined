package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Whether a blast has open sky over it, or gets through to it. */
class OpennessTest {
    /** What is there from the blast up; above that there is only sky. */
    private record Column(Block... blocks) implements BlockGetter {
        @Override
        public BlockState getBlockState(BlockPos pos) {
            return (pos.getY() < this.blocks.length ? this.blocks[pos.getY()] : Blocks.AIR).defaultBlockState();
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return this.getBlockState(pos).getFluidState();
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public int getMinY() {
            return 0;
        }

        boolean lets(float power, float total) {
            return Openness.through(this, BlockPos.ZERO, this.blocks.length, power, total);
        }
    }

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // Tags come with a world's data, which there is none of here.
        BuiltInRegistries.FLUID.prepareTagReload(new TagLoader.LoadResult<>(Registries.FLUID, Map.of(FluidTags.WATER,
            List.of(BuiltInRegistries.FLUID.wrapAsHolder(Fluids.WATER), BuiltInRegistries.FLUID.wrapAsHolder(Fluids.FLOWING_WATER))))).apply();
    }

    @Test
    void aStackBreaksARoofThatOneOfItDoesNot() {
        Column roof = new Column(Blocks.AIR, Blocks.AIR, Blocks.AIR, Blocks.STONE);
        assertFalse(roof.lets(4.0F, 4.0F));
        assertTrue(roof.lets(4.0F, 16.0F));
        assertFalse(new Column(Blocks.AIR, Blocks.STONE, Blocks.STONE, Blocks.STONE).lets(4.0F, 16.0F));
        assertFalse(new Column(Blocks.AIR, Blocks.OBSIDIAN).lets(4.0F, 48.0F));
    }

    @Test
    void aStackReachesNoFurtherThanOneOfIt() {
        // A single blast of the same size gets through here.
        Column high = new Column(Blocks.AIR, Blocks.AIR, Blocks.AIR, Blocks.AIR, Blocks.AIR, Blocks.AIR, Blocks.AIR, Blocks.AIR, Blocks.DIRT);
        assertTrue(high.lets(16.0F, 16.0F));
        assertFalse(high.lets(4.0F, 16.0F));
    }

    @Test
    void shallowWaterLeavesTheSkyOpen() {
        assertTrue(new Column(Blocks.WATER, Blocks.WATER, Blocks.WATER).lets(16.0F, 16.0F));
        // But it keeps the blast from breaking what is over it.
        assertFalse(new Column(Blocks.WATER, Blocks.WATER, Blocks.ICE).lets(16.0F, 16.0F));
        // And a lake over the roof of a cave is no way out.
        assertFalse(new Column(Blocks.AIR, Blocks.DIRT, Blocks.WATER, Blocks.WATER).lets(16.0F, 16.0F));
    }
}
