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

package xyz.jonesdev.sonar.common.verification;

import org.jetbrains.annotations.NotNull;
import xyz.jonesdev.sonar.api.Sonar;
import xyz.jonesdev.sonar.api.antibot.SonarUser;
import xyz.jonesdev.sonar.api.antibot.protocol.ProtocolVersion;
import xyz.jonesdev.sonar.common.protocol.SonarPacket;
import xyz.jonesdev.sonar.common.protocol.SonarPacketDecoder;
import xyz.jonesdev.sonar.common.protocol.SonarPacketEncoder;
import xyz.jonesdev.sonar.common.protocol.SonarPacketRegistry;
import xyz.jonesdev.sonar.common.protocol.packets.configuration.FinishConfigurationPacket;
import xyz.jonesdev.sonar.common.protocol.packets.configuration.KnownPacksPacket;
import xyz.jonesdev.sonar.common.protocol.packets.login.LoginAcknowledgedPacket;
import xyz.jonesdev.sonar.common.protocol.packets.play.ClientInformationPacket;
import xyz.jonesdev.sonar.common.protocol.packets.play.KeepAlivePacket;
import xyz.jonesdev.sonar.common.protocol.packets.play.PluginMessagePacket;
import xyz.jonesdev.sonar.common.util.EaglerConnection;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static xyz.jonesdev.sonar.common.protocol.SonarPacketPreparer.*;

public final class LoginHandler extends VerificationHandler {

  public LoginHandler(final @NotNull SonarUser user) {
    super(user);

    // Start initializing the actual join process for pre-1.20.2 clients
    if (user.getProtocolVersion().lessThan(ProtocolVersion.MINECRAFT_1_20_2)) {
      // This trick helps in reducing unnecessary outgoing server traffic
      // by avoiding sending other packets to clients that are potentially bots.
      if (user.getProtocolVersion().lessThan(ProtocolVersion.MINECRAFT_1_8)) {
        user.channel().eventLoop().schedule(this::markSuccess, 100L, TimeUnit.MILLISECONDS);
      } else {
        /*
         * The purpose of this KeepAlive packet is to confirm that the connection
         * is active and legitimate, thereby preventing bot connections that
         * could flood the server with login attempts and other unwanted traffic.
         */
        user.write(PRE_JOIN_KEEP_ALIVE);
      }
    }
  }

  private boolean receivedClientInfo, receivedClientBrand, acknowledgedLogin;
  private boolean waitingKnownPacks, waitingFinishConfiguration;
  private int expectedKeepAliveId = PRE_JOIN_KEEP_ALIVE_ID;

  @Override
  public void handle(final @NotNull SonarPacket packet) {
    if (packet instanceof KeepAlivePacket) {
      // This is the first packet we expect from the client
      final KeepAlivePacket keepAlive = (KeepAlivePacket) packet;

      // Check if the KeepAlive ID matches the expected ID
      final long keepAliveId = keepAlive.getId();
      checkState(keepAliveId == expectedKeepAliveId,
        "expected K ID " + expectedKeepAliveId + " but got " + keepAliveId);

      // Immediately verify the player if they do not need any configuration (pre-1.20.2)
      if (expectedKeepAliveId != 0) {
        // EaglerXServer only sends our packets once the client has finished the Eagler handshake
        if (user.isEagler()) {
          validateEaglerConnection();
        }

        if (user.getProtocolVersion().lessThan(ProtocolVersion.MINECRAFT_1_20_2)) {
          markSuccess();
        } else {
          markAcknowledged();
        }

        // Disable the check for any further packets the client might send
        // while loading the world (or similar).
        expectedKeepAliveId = 0;
      }
    } else if (packet instanceof LoginAcknowledgedPacket) {
      // Prevent users from sending multiple LoginAcknowledged packets
      checkState(!acknowledgedLogin, "sent duplicate login ack");
      // Update state, so we're able to send/receive packets during the CONFIG state
      updateEncoderDecoderState(SonarPacketRegistry.CONFIG);
      // Perform the KeepAlive check now (config, not pre-config)
      user.write(PRE_JOIN_KEEP_ALIVE);
    } else if (packet instanceof KnownPacksPacket) {
      final List<KnownPacksPacket.KnownPack> knownPacks = ((KnownPacksPacket) packet).getKnownPacks();

      // Make sure we are expecting a KnownPacks packet
      checkState(waitingKnownPacks, "unexpected known packs");
      waitingKnownPacks = false;

      // Vanilla clients only select the packs they actually have, which is the core pack of their version
      if (knownPacks.size() != 1 || !getVanillaKnownPacks(user.getProtocolVersion()).contains(knownPacks.get(0))) {
        // Heavily modded clients and clients that translate between versions don't answer like vanilla clients,
        // so the user can configure Sonar to make these players solve the CAPTCHA instead.
        if (Sonar.get0().getConfig().getVerification().getKnownPacks().isCaptchaOnFail()) {
          user.setForceCaptcha(true);
        } else {
          fail("invalid known packs: " + knownPacks.size());
          return;
        }
      }

      writeConfiguration();
    } else if (packet instanceof FinishConfigurationPacket) {
      // Make sure the client only finishes the configuration after we did
      checkState(waitingFinishConfiguration, "unexpected finish configuration");
      // Update the encoder and decoder state because we're currently in the CONFIG state
      updateEncoderDecoderState(SonarPacketRegistry.GAME);
      if (!user.isGeyser()) {
        validateClientInformation();
      }
      markSuccess();
    } else if (packet instanceof ClientInformationPacket) {
      final ClientInformationPacket clientInformation = (ClientInformationPacket) packet;

      if (!user.isGeyser()) {
        checkState(clientInformation.getViewDistance() >= 2,
          "view distance: " + clientInformation.getViewDistance());
      }

      receivedClientInfo = true;
    } else if (packet instanceof PluginMessagePacket) {
      final PluginMessagePacket pluginMessage = (PluginMessagePacket) packet;

      // TODO: Resolve as namespace (?)
      final boolean usingModernChannel = pluginMessage.getChannel().equals("minecraft:brand");
      final boolean usingLegacyChannel = pluginMessage.getChannel().equals("MC|Brand");

      // Skip this payload if it does not contain client brand information
      if (!usingModernChannel && !usingLegacyChannel) {
        return;
      }

      // Validate the client branding using a regex to filter unwanted characters.
      if (Sonar.get0().getConfig().getVerification().getBrand().isEnabled()) {
        // Make sure the player isn't sending the client brand multiple times
        checkState(!receivedClientBrand, "sent duplicate client brand");

        validateClientBrand(pluginMessage.getData());
      }

      receivedClientBrand = true;
    }
  }

  private void markAcknowledged() {
    acknowledgedLogin = true;
    // Ask 1.20.5+ clients which data packs they know before sending them the registries.
    // We don't check Geyser players since they are not connecting using a vanilla Java client.
    if (!user.isGeyser() && user.getProtocolVersion().greaterThanOrEquals(ProtocolVersion.MINECRAFT_1_20_5)) {
      user.write(getKnownPacksPacket(user.getProtocolVersion()));
      waitingKnownPacks = true;
    } else {
      writeConfiguration();
    }
  }

  private void writeConfiguration() {
    waitingFinishConfiguration = true;
    // Write the new RegistrySync packets to the buffer
    for (final SonarPacket packet : getRegistryPackets(user.getProtocolVersion())) {
      user.delayedWrite(packet);
    }
    // Write the tags because Mojang decided to screw everyone over in 26.1.
    final SonarPacket tags = getTagsPacket(user.getProtocolVersion());
    if (tags != null) {
      user.delayedWrite(tags);
    }
    // Write the FinishConfiguration packet to the buffer
    user.delayedWrite(FinishConfigurationPacket.INSTANCE);
    // Send all packets in one flush
    user.channel().flush();
  }

  private void markSuccess() {
    if (user.channel().isActive()) {
      if (!Sonar.get0().getConfig().getVerification().getValidNameRegex().matcher(user.getUsername()).matches()) {
        user.disconnect(Sonar.get0().getConfig().getVerification().getInvalidUsername());
        return;
      }

      // Pass the player to the next verification handler
      final GravityHandler gravityHandler = new GravityHandler(user, this);
      user.channel().pipeline().get(SonarPacketDecoder.class).setListener(gravityHandler);
    }
  }

  /**
   * Validates the data the client sent during the Eagler handshake (before Sonar received the login).
   * <br>
   * Every Eaglercraft client needs a skin, so clients always upload one during the handshake.
   * The official EaglercraftX 1.8 and Eaglercraft 1.12.2 clients also always upload their cape;
   * if they use handshake v4 or newer, they also always upload the UUID of their client brand.
   * Other (modern) Eaglercraft clients don't necessarily do this, so we only check their skin.
   * <a href="https://github.com/Eaglercraft-Archive/EaglercraftX-1_8-workspace/blob/main/src/main/java/net/lax1dude/eaglercraft/v1_8/socket/protocol/handshake/HandshakerInstance.java">HandshakerInstance</a>
   */
  private void validateEaglerConnection() {
    final EaglerConnection eagler = EaglerConnection.of(user.channel());
    // Skip these checks if EaglerXServer doesn't provide the information we need
    if (eagler == null) {
      return;
    }

    // We don't know what the legacy (v1) handshake sends, so we only check newer handshakes
    if (eagler.getHandshakeProtocol() >= 2) {
      checkState(eagler.hasProfileData("skin_v1") || eagler.hasProfileData("skin_v2"),
        "didn't send eagler skin " + eagler.getProfileData().keySet());
      if (user.getProtocolVersion().equals(ProtocolVersion.MINECRAFT_1_8)
        || user.getProtocolVersion().greaterThanOrEquals(ProtocolVersion.MINECRAFT_1_12)
        && user.getProtocolVersion().lessThanOrEquals(ProtocolVersion.MINECRAFT_1_12_2)) {
        checkState(eagler.hasProfileData("cape_v1"),
          "didn't send eagler cape " + eagler.getProfileData().keySet());
        if (eagler.getHandshakeProtocol() >= 4) {
          final byte[] brandUUID = eagler.getProfileData("brand_uuid_v1");
          checkState(brandUUID != null && brandUUID.length == 16,
            "didn't send eagler brand " + eagler.getProfileData().keySet());
        }
      }
    }

    // Browsers always send an Origin header when opening a WebSocket connection.
    // This header can easily be spoofed, so we only make the player solve the CAPTCHA.
    if (eagler.getOrigin() == null) {
      user.setForceCaptcha(true);
    }
  }

  void validateClientInformation() {
    checkState(receivedClientInfo, "didn't send client settings");
    checkState(receivedClientBrand, "didn't send client brand");
  }

  private void updateEncoderDecoderState(final @NotNull SonarPacketRegistry registry) {
    // Update the packet registry state in the encoder and decoder pipelines
    user.channel().pipeline().get(SonarPacketDecoder.class).updateRegistry(registry);
    user.channel().pipeline().get(SonarPacketEncoder.class).updateRegistry(registry);
  }

  private void validateClientBrand(final byte @NotNull [] data) {
    // Check if the client brand is too short. It has to have at least 2 bytes.
    checkState(data.length > 1, "client brand is too short");
    // Check if the decoded client brand string is too long
    checkState(data.length < Sonar.get0().getConfig().getVerification().getBrand().getMaxLength(),
      "client brand contains too much data: " + data.length);
    // https://discord.com/channels/923308209769426994/1116066363887321199/1256929441053933608
    String brand = new String(data, StandardCharsets.UTF_8);
    // Remove the invalid character at the beginning of the client brand
    if (user.getProtocolVersion().greaterThanOrEquals(ProtocolVersion.MINECRAFT_1_8) && brand.length() > 1) {
      brand = brand.substring(1);
    }
    // Regex pattern for validating client brands
    final Pattern pattern = Sonar.get0().getConfig().getVerification().getBrand().getValidRegex();
    checkState(pattern.matcher(brand).matches(), "client brand does not match pattern: " + brand);
  }
}
