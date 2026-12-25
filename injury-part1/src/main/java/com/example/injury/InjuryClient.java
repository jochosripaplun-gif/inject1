package com.example.injury;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityFeatureRendererRegistrationCallback;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.render.entity.feature.FeatureRenderer;
import net.minecraft.client.render.entity.feature.FeatureRendererContext;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class InjuryClient implements ClientModInitializer {
    private static final Map<UUID, byte[]> WOUNDS = new ConcurrentHashMap<>();

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(Injuries.SYNC, (client, handler, buf, sender) -> {
            UUID id = buf.readUuid();
            byte[] levels = new byte[Injuries.SIZE];
            buf.readBytes(levels);
            WOUNDS.put(id, levels);
        });
        LivingEntityFeatureRendererRegistrationCallback.EVENT.register((type, renderer, helper, context) -> {
            if (renderer instanceof PlayerEntityRenderer player) helper.register(new Wounds(player));
        });
    }

    private static class Wounds extends FeatureRenderer<AbstractClientPlayerEntity, PlayerEntityModel<AbstractClientPlayerEntity>> {
        Wounds(FeatureRendererContext<AbstractClientPlayerEntity, PlayerEntityModel<AbstractClientPlayerEntity>> context) {
            super(context);
        }

        @Override
        public void render(MatrixStack matrices, VertexConsumerProvider consumers, int light, AbstractClientPlayerEntity entity,
                           float limbAngle, float limbDistance, float tickDelta, float progress, float yaw, float pitch) {
            byte[] levels = WOUNDS.get(entity.getUuid());
            if (levels == null || entity.isInvisible()) return;
            for (int i = 0; i < Injuries.SIZE; i++) {
                if (levels[i] <= 0) continue;
                Identifier texture = new Identifier("injury",
                        "textures/wound/" + i / Injuries.TYPES + "_" + i % Injuries.TYPES + "_" + levels[i] + ".png");
                VertexConsumer vc = consumers.getBuffer(RenderLayer.getEntityTranslucent(texture));
                getContextModel().render(matrices, vc, light, OverlayTexture.DEFAULT_UV, 1f, 1f, 1f, 1f);
            }
        }
    }
}
