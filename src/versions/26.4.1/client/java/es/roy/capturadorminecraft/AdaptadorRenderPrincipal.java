package es.roy.capturadorminecraft;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;

/**
 * Acceso al objetivo de renderizado principal para Minecraft 26.4.1.
 * Este adaptador mantiene aislado el cambio de API entre versiones.
 */
public final class AdaptadorRenderPrincipal {
    private AdaptadorRenderPrincipal() {
    }

    public static RenderTarget obtener(Minecraft cliente) {
        return cliente.gameRenderer.mainRenderTarget();
    }
}
