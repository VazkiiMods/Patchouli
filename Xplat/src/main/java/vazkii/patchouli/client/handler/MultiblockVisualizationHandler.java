package vazkii.patchouli.client.handler;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.datafixers.util.Pair;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import org.joml.Matrix4fc;

import org.jspecify.annotations.NullUnmarked;
import vazkii.patchouli.api.IMultiblock;
import vazkii.patchouli.client.base.ClientTicker;
import vazkii.patchouli.client.base.PersistentData.Bookmark;
import vazkii.patchouli.client.multiblock.GhostBlockGeometry;
import vazkii.patchouli.client.multiblock.MultiblockTintWrapper;
import vazkii.patchouli.common.multiblock.AbstractMultiblock;
import vazkii.patchouli.common.multiblock.StateMatcher;
import vazkii.patchouli.common.util.RotationUtil;

import java.util.Collection;
import java.util.Objects;
import java.util.SequencedMap;
import java.util.function.Function;

public final class MultiblockVisualizationHandler {
	public static final MultiblockVisualizationHandler INSTANCE = new MultiblockVisualizationHandler();

	private boolean hasMultiblock;
	private Bookmark bookmark;
	private IMultiblock multiblock;
	private Component name;
	private BlockPos pos;
	private boolean isAnchored;
	private Rotation facingRotation;
	private Function<BlockPos, BlockPos> offsetApplier;
	private int blocks, blocksDone, airFilled;
	private int timeComplete;
	private BlockState lookingState;
	private BlockPos lookingPos;

	public boolean hasMultiblock() {
		return hasMultiblock;
	}

	public void setHasMultiblock(boolean hasMultiblock) {
		this.hasMultiblock = hasMultiblock;
	}

	public Bookmark bookmark() {
		return bookmark;
	}

	public Component name() {
		return name;
	}

	public BlockState getLookingState() {
		return lookingState;
	}

	public BlockPos getLookingPos() {
		return lookingPos;
	}

	public int getTimeComplete() {
		return timeComplete;
	}

	public float getProgress() {
		return (float) blocksDone / Math.max(1, blocks);
	}

	public String getProgressString() {
		return blocksDone + "/" + blocks;
	}

	public boolean isComplete() {
		return blocksDone == blocks && airFilled > 0;
	}

	public void setMultiblock(IMultiblock multiblock, Component name, Bookmark bookmark, boolean flip) {
		setMultiblock(multiblock, name, bookmark, flip, pos -> pos);
	}

	public void setMultiblock(IMultiblock multiblock, Component name, Bookmark bookmark, boolean flip, Function<BlockPos, BlockPos> offsetApplier) {
		if (flip && hasMultiblock) {
			hasMultiblock = false;
		} else {
			this.multiblock = multiblock;
			this.name = name;
			this.bookmark = bookmark;
			this.offsetApplier = offsetApplier;
			pos = null;
			hasMultiblock = multiblock != null;
			isAnchored = false;
		}
	}

	public void onWorldRenderLast(PoseStack ms, Matrix4fc pose) {
		if (hasMultiblock && multiblock != null) {
			renderMultiblock(Minecraft.getInstance().level, ms, pose);
		}
	}

	public void anchorTo(BlockPos target, Rotation rot) {
		pos = target;
		facingRotation = rot;
		isAnchored = true;
	}

	public InteractionResult onPlayerInteract(Player player, Level world, InteractionHand hand, BlockHitResult hit) {
		if (hasMultiblock && !isAnchored && player == Minecraft.getInstance().player) {
			anchorTo(hit.getBlockPos(), getRotation(player));
			return InteractionResult.SUCCESS;
		}
		return InteractionResult.PASS;
	}

	public void onClientTick(Minecraft mc) {
		if (Minecraft.getInstance().level == null) {
			hasMultiblock = false;
		} else if (isAnchored && blocks == blocksDone && airFilled == 0) {
			timeComplete++;
			if (timeComplete == 14) {
				Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.0F));
			}
		} else {
			timeComplete = 0;
		}
	}

	public void renderMultiblock(Level world, PoseStack poseStack, Matrix4fc pose) {
        if (!(multiblock instanceof AbstractMultiblock abstractMultiblock)) return;
        Minecraft mc = Minecraft.getInstance();
		if (!isAnchored) {
			facingRotation = getRotation(mc.player);
			if (mc.hitResult instanceof BlockHitResult) {
				pos = ((BlockHitResult) mc.hitResult).getBlockPos();
			}
		} else if (pos.distToCenterSqr(mc.player.position()) > 64 * 64) {
			return;
		}

		if (pos == null) {
			return;
		}
		if (multiblock.isSymmetrical()) {
			facingRotation = Rotation.NONE;
		}

        poseStack.pushPose();
		Vec3 camera = mc.gameRenderer.getMainCamera().position();
		poseStack.translate(camera.scale(-1));
        poseStack.scale(1.00001f, 1.00001f, 1.00001f);

		BlockPos checkPos = null;
		if (mc.hitResult instanceof BlockHitResult blockRes) {
			checkPos = blockRes.getBlockPos().relative(blockRes.getDirection());
		}

		blocks = blocksDone = airFilled = 0;
		lookingState = null;
		lookingPos = checkPos;

        ModelBlockRenderer blockRenderer = new ModelBlockRenderer(false, false, mc.getBlockColors());
        MultiblockTintWrapper tintWrapper = new MultiblockTintWrapper(abstractMultiblock);

		Pair<BlockPos, Collection<IMultiblock.SimulateResult>> sim = multiblock.simulate(world, getStartPos(), getFacingRotation(), true);
		for (IMultiblock.SimulateResult r : sim.getSecond()) {
            final float alpha;
			if (Objects.equals(r.getWorldPosition(), checkPos)) {
				lookingState = r.getStateMatcher().getDisplayedState(ClientTicker.ticksInGame);
				alpha = 0.6F + (float) (Math.sin(ClientTicker.total * 0.3F) + 1F) * 0.1F;
			} else {
                alpha = 0.3F;
            }

			if (r.getStateMatcher() != StateMatcher.ANY) {
				boolean air = r.getStateMatcher() == StateMatcher.AIR;
				if (!air) {
					blocks++;
				}

				if (!r.test(world, facingRotation)) {
					BlockState state = r.getStateMatcher().getDisplayedState(ClientTicker.ticksInGame).rotate(facingRotation);
					float scale = 1;
					if (state.isAir()) {
						state = Blocks.RED_CONCRETE.defaultBlockState();
						scale = 0.3F;
					}
                    float offset = (1 - scale) / 2f;
                    BlockPos worldPos = r.getWorldPosition();
                    // Code adapted from Chisels & Bits
                    poseStack.pushPose();
                    poseStack.translate(worldPos.getX() + offset, worldPos.getY() + offset, worldPos.getZ() + offset);
                    poseStack.scale(scale, scale, scale);
                    blockRenderer.tesselateBlock(
                        (x, y, z, quad, instance) -> putBakedQuad(poseStack, mc.renderBuffers().bufferSource(), x, y, z, quad, instance, alpha),
                        0, 0, 0,
                        tintWrapper,
                        worldPos,
                        state,
                        mc.getModelManager().getBlockStateModelSet().get(state),
                        42L);
                    poseStack.popPose();
					if (air) {
						airFilled++;
					}
				} else if (!air) {
					blocksDone++;
				}
			}
		}

		if (!isAnchored) {
			blocks = blocksDone = 0;
		}

		poseStack.popPose();
	}

	public IMultiblock getMultiblock() {
		return multiblock;
	}

	public boolean isAnchored() {
		return isAnchored;
	}

	public Rotation getFacingRotation() {
		return multiblock.isSymmetrical() ? Rotation.NONE : facingRotation;
	}

	public BlockPos getStartPos() {
		return offsetApplier.apply(pos);
	}

	/**
	 * Returns the Rotation of a multiblock structure based on the given entity's facing direction.
	 */
	private Rotation getRotation(Entity entity) {
		return RotationUtil.rotationFromFacing(entity.getDirection());
	}

    // Code adapted from Chisels & Bits
    private static void putBakedQuad(PoseStack poseStack, MultiBufferSource.BufferSource bufferSource, float x, float y, float z, BakedQuad quad, QuadInstance instance, float alpha) {
        poseStack.pushPose();
        poseStack.translate(x, y, z);
        VertexConsumer buffer = new AlphaSettingVertexConsumer(alpha, bufferSource.getBuffer(RenderTypes.translucentMovingBlock()));
        buffer.putBakedQuad(poseStack.last(), quad, instance);
        poseStack.popPose();
    }

    // Code adapted from Chisels & Bits
    @NullUnmarked
    private record AlphaSettingVertexConsumer(int alpha, VertexConsumer delegate) implements VertexConsumer {
        private AlphaSettingVertexConsumer(float alpha, VertexConsumer delegate) {
            this((int) (alpha * 255F), delegate);
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            return delegate.addVertex(x, y, z);
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            return delegate.setColor(red, green, blue, this.alpha);
        }

        @Override
        public VertexConsumer setColor(int color) {
            return delegate.setColor((color >> 24) & 0xFF, (color >> 16) & 0xFF, (color >> 8) & 0xFF, color & 0xFF);
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            return delegate.setUv(u, v);
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            return delegate.setUv1(u, v);
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            return delegate.setUv2(u, v);
        }

        @Override
        public VertexConsumer setNormal(float normalX, float normalY, float normalZ) {
            return delegate.setNormal(normalX, normalY, normalZ);
        }

        @Override
        public VertexConsumer setLineWidth(float lineWidth) {
            return delegate.setLineWidth(lineWidth);
        }
    }
}
