/*
 * Copyright (C) 2025 Sonar Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package xyz.jonesdev.sonar.common.util;

import io.netty.channel.Channel;
import lombok.experimental.UtilityClass;
import org.jetbrains.annotations.NotNull;
import xyz.jonesdev.sonar.api.antibot.protocol.ProtocolVersion;

import java.net.InetAddress;

@UtilityClass
public class EaglerUtil {
  // Pipeline handler names used by EaglerXServer:
  // https://github.com/lax1dude/eaglerxserver/blob/main/core/src/main/java/net/lax1dude/eaglercraft/backend/server/base/pipeline/PipelineTransformer.java
  /**
   * Runs the Eagler handshake and synthesizes the vanilla Handshake/LoginStart packets.
   * It is removed once the client has finished the Eagler login and entered the play state.
   */
  public static final String H_EAGLER_HANDSHAKE = "eagler-handshake";
  /**
   * Unwraps WebSocket binary frames; one frame always contains exactly one Minecraft packet (no length prefix).
   */
  public static final String H_EAGLER_FRAME_CODEC = "eagler-frame-codec";
  // EaglerXRewind handlers that translate legacy (1.5.2) Eaglercraft clients to the 1.8 protocol
  private static final String H_EAGLER_REWIND_CODEC = "eagler-rewind-codec";
  private static final String H_EAGLER_REWIND_DECODER = "eagler-rewind-decoder";

  public boolean isEaglerConnection(final @NotNull Channel channel) {
    return channel.pipeline().get(H_EAGLER_HANDSHAKE) != null
      || channel.pipeline().get(H_EAGLER_FRAME_CODEC) != null;
  }

  /**
   * @return whether the Eagler connection is a legacy client translated by EaglerXRewind.
   * The packets these clients send are translated, so they cannot be verified like vanilla 1.8 clients.
   */
  public boolean isRewindConnection(final @NotNull Channel channel) {
    return channel.pipeline().get(H_EAGLER_REWIND_CODEC) != null
      || channel.pipeline().get(H_EAGLER_REWIND_DECODER) != null;
  }

  /**
   * @return the name of the protocol version, marked as Eagler if necessary (used for logging)
   */
  public @NotNull String formatProtocol(final @NotNull ProtocolVersion protocolVersion, final boolean eagler) {
    return eagler ? "Eagler " + protocolVersion.getName() : protocolVersion.getName();
  }

  /**
   * Eagler connections usually go through a reverse proxy (nginx, Caddy, Cloudflare, ...).
   * If the real IP is not forwarded, all Eagler players appear to come from the address of that proxy.
   *
   * @return whether the address is most likely the address of a reverse proxy instead of the player
   */
  public boolean isLikelyReverseProxyAddress(final @NotNull InetAddress inetAddress) {
    return inetAddress.isLoopbackAddress()
      || inetAddress.isAnyLocalAddress()
      || inetAddress.isSiteLocalAddress();
  }
}
