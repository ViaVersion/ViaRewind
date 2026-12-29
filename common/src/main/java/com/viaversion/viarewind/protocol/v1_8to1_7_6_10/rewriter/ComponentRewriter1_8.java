/*
 * This file is part of ViaRewind - https://github.com/ViaVersion/ViaRewind
 * Copyright (C) 2018-2027 ViaVersion and contributors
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
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package com.viaversion.viarewind.protocol.v1_8to1_7_6_10.rewriter;

import com.viaversion.viarewind.protocol.v1_8to1_7_6_10.Protocol1_8To1_7_6_10;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.libs.gson.JsonElement;
import com.viaversion.viaversion.libs.gson.JsonObject;
import com.viaversion.viaversion.libs.gson.JsonPrimitive;
import com.viaversion.viaversion.protocols.v1_8to1_9.packet.ClientboundPackets1_8;
import com.viaversion.viaversion.rewriter.text.JsonNBTComponentRewriter;

public class ComponentRewriter1_8 extends JsonNBTComponentRewriter<ClientboundPackets1_8> {

    public ComponentRewriter1_8(final Protocol1_8To1_7_6_10 protocol) {
        super(protocol, ReadType.JSON);
    }

    @Override
    public void processText(final UserConnection connection, final JsonElement element) {
        super.processText(connection, element);
        if (!(element instanceof final JsonObject object) || object.has("text") || object.has("translate")) {
            return;
        }

        // 1.7 clients disconnect on score and selector components, use the text 1.8 clients show for them
        if (object.remove("score") instanceof final JsonObject score) {
            object.addProperty("text", score.get("value") instanceof final JsonPrimitive value ? value.getAsString() : "");
        } else if (object.remove("selector") instanceof final JsonPrimitive selector) {
            object.addProperty("text", selector.getAsString());
        }
    }

    @Override
    protected void handleHoverEvent(final UserConnection connection, final JsonObject hoverEvent) {
        processText(connection, hoverEvent.get("value")); // Read as component for all actions
    }
}
