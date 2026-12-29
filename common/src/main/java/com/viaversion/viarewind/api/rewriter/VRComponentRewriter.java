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
package com.viaversion.viarewind.api.rewriter;

import com.viaversion.viabackwards.api.data.TranslatableMappings;
import com.viaversion.viarewind.api.data.RewindMappingDataLoader;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.protocol.Protocol;
import com.viaversion.viaversion.api.protocol.packet.ClientboundPacketType;
import com.viaversion.viaversion.libs.gson.JsonArray;
import com.viaversion.viaversion.libs.gson.JsonObject;
import com.viaversion.viaversion.rewriter.text.JsonNBTComponentRewriter;
import java.util.HashMap;
import java.util.Map;

public class VRComponentRewriter<C extends ClientboundPacketType> extends JsonNBTComponentRewriter<C> {

    private static final Map<String, Map<String, String>> TRANSLATABLES = new HashMap<>();

    static {
        TranslatableMappings.fillTranslatables(RewindMappingDataLoader.INSTANCE.loadFromDataDir("translation-mappings.json"), TRANSLATABLES);
    }

    private final Map<String, String> translatables;

    public VRComponentRewriter(final Protocol<C, ?, ?, ?> protocol, final String version) {
        super(protocol, ReadType.JSON);
        this.translatables = TRANSLATABLES.getOrDefault(version, Map.of());
    }

    @Override
    protected void handleTranslate(final JsonObject object, final String translate) {
        final String text = translatables.get(translate);
        if (text == null) {
            return;
        }

        // Clients crash if the text needs more arguments than sent
        final int arguments = object.get("with") instanceof final JsonArray with ? with.size() : 0;
        if (text.chars().filter(c -> c == '%').count() <= arguments) {
            object.addProperty("translate", text);
        }
    }

    @Override
    protected void handleHoverEvent(final UserConnection connection, final JsonObject hoverEvent) {
        processText(connection, hoverEvent.get("value"));
    }
}
