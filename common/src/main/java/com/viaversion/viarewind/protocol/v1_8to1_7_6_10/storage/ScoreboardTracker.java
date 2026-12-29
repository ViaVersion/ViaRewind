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
package com.viaversion.viarewind.protocol.v1_8to1_7_6_10.storage;

import com.viaversion.viarewind.protocol.v1_7_6_10to1_7_2_5.packet.ClientboundPackets1_7_2_5;
import com.viaversion.viarewind.protocol.v1_8to1_7_6_10.Protocol1_8To1_7_6_10;
import com.viaversion.viaversion.api.connection.StoredObject;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.type.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class ScoreboardTracker extends StoredObject {
    private final HashMap<String, List<String>> teams = new HashMap<>();
    private final HashSet<String> objectives = new HashSet<>();
    private final HashMap<String, ScoreTeam> scoreTeams = new HashMap<>();
    private final HashMap<String, Byte> teamColors = new HashMap<>();
    private final HashSet<String> scoreTeamNames = new HashSet<>();
    private final HashMap<Byte, String> colorDependentSidebar = new HashMap<>();
    private final HashMap<String, String> teamNameTagVisibilities = new HashMap<>();
    private String colorIndependentSidebar;

    public ScoreboardTracker(UserConnection user) {
        super(user);
    }

    public void addPlayerToTeam(String player, String team) {
        // Players can only be in one team, clients also remove them from the previous one
        for (List<String> teamPlayers : teams.values()) {
            teamPlayers.remove(player);
        }
        teams.computeIfAbsent(team, key -> new ArrayList<>()).add(player);
    }

    public void setTeamColor(String team, Byte color) {
        teamColors.put(team, color);
    }

    public Optional<Byte> getTeamColor(String team) {
        return Optional.ofNullable(teamColors.get(team));
    }

    public void addTeam(String team) {
        teams.computeIfAbsent(team, key -> new ArrayList<>());
    }

    public void removeTeam(String team) {
        teams.remove(team);
        scoreTeams.remove(team);
        teamColors.remove(team);
        teamNameTagVisibilities.remove(team);
    }

    public boolean teamExists(String team) {
        return teams.containsKey(team);
    }

    public void removePlayerFromTeam(String player, String team) {
        List<String> teamPlayers = teams.get(team);
        if (teamPlayers != null) teamPlayers.remove(player);
    }

    public boolean isPlayerInTeam(String player, String team) {
        List<String> teamPlayers = teams.get(team);
        return teamPlayers != null && teamPlayers.contains(player);
    }

    public boolean isPlayerInTeam(String player) {
        for (List<String> teamPlayers : teams.values()) {
            if (teamPlayers.contains(player)) return true;
        }
        return false;
    }

    public Optional<Byte> getPlayerTeamColor(String player) {
        Optional<String> team = getTeam(player);
        return team.isPresent() ? getTeamColor(team.get()) : Optional.empty();
    }

    public Optional<String> getTeam(String player) {
        for (Map.Entry<String, List<String>> entry : teams.entrySet())
            if (entry.getValue().contains(player))
                return Optional.of(entry.getKey());
        return Optional.empty();
    }

    public void setTeamNameTagVisibility(String team, String visibility) {
        teamNameTagVisibilities.put(team, visibility);
    }

    public String getTeamNameTagVisibility(String team) {
        return teamNameTagVisibilities.getOrDefault(team, "always");
    }

    public boolean isNametagHidden(String username) {
        final Optional<String> team = getTeam(username);
        if (team.isEmpty()) {
            return false;
        }
        final String ownUsername = getUser().getProtocolInfo().getUsername();
        final Optional<String> ownTeam = getTeam(ownUsername);
        return switch (getTeamNameTagVisibility(team.get())) {
            case "never" -> true;
            case "hideForOtherTeams" -> ownTeam.isPresent() && !ownTeam.equals(team);
            case "hideForOwnTeam" -> ownTeam.equals(team) && !username.equals(ownUsername);
            default -> false;
        };
    }

    public List<String> getTeamMembers(String team) {
        return teams.getOrDefault(team, new ArrayList<>());
    }

    public void addObjective(String name) {
        objectives.add(name);
    }

    public void removeObjective(String name) {
        objectives.remove(name);
        colorDependentSidebar.values().removeIf(name::equals);
        if (name.equals(colorIndependentSidebar)) {
            colorIndependentSidebar = null;
        }
    }

    public boolean objectiveExists(String name) {
        return objectives.contains(name);
    }

    public String sendTeamForScore(String score) {
        if (score.length() <= 16) return score;
        if (scoreTeams.containsKey(score)) return scoreTeams.get(score).name;

        // Find the longest window score[i, i+l) that:
        // - is not already claimed as a team name
        // - keeps prefix (score[0,i)) at most 16 chars i <= 16
        // - keeps suffix (score[i+l, end)) at most 16 chars score.length()-l-i <= 16
        for (int l = 16; l >= 1; l--) {
            final int iMax = Math.min(16, score.length() - l);
            final int iMin = Math.max(0, score.length() - l - 16);
            for (int i = iMax; i >= iMin; i--) {
                final String name = score.substring(i, i + l);
                if (scoreTeamNames.contains(name) || teams.containsKey(name)) {
                    continue;
                }

                final String prefix = score.substring(0, i);
                final String suffix = i + l >= score.length() ? "" : score.substring(i + l);

                final ScoreTeam scoreTeam = new ScoreTeam(name, prefix, suffix);
                scoreTeams.put(score, scoreTeam);
                scoreTeamNames.add(name);

                final PacketWrapper teamPacket = PacketWrapper.create(ClientboundPackets1_7_2_5.SET_PLAYER_TEAM, getUser());
                teamPacket.write(Types.STRING, name);
                teamPacket.write(Types.BYTE, (byte) 0);
                teamPacket.write(Types.STRING, "ViaRewind");
                teamPacket.write(Types.STRING, prefix);
                teamPacket.write(Types.STRING, suffix);
                teamPacket.write(Types.BYTE, (byte) 0);
                teamPacket.write(Types.SHORT, (short) 1);
                teamPacket.write(Types.STRING, name);
                teamPacket.send(Protocol1_8To1_7_6_10.class);

                return name;
            }
        }

        return score;
    }

    public String removeTeamForScore(String score) {
        ScoreTeam scoreTeam = scoreTeams.remove(score);
        if (scoreTeam == null) return score;
        scoreTeamNames.remove(scoreTeam.name);

        PacketWrapper teamPacket = PacketWrapper.create(ClientboundPackets1_7_2_5.SET_PLAYER_TEAM, getUser());
        teamPacket.write(Types.STRING, scoreTeam.name);
        teamPacket.write(Types.BYTE, (byte) 1);
        teamPacket.send(Protocol1_8To1_7_6_10.class);

        return scoreTeam.name;
    }

    /**
     * Returns the sidebar objective a 1.8 client would display, preferring the one of the team color.
     *
     * @param player player name
     * @return objective name, or an empty string if no sidebar is set
     */
    public String getActiveSidebar(final String player) {
        final String sidebar = getPlayerTeamColor(player).map(colorDependentSidebar::get).orElse(colorIndependentSidebar);
        return sidebar == null ? "" : sidebar;
    }

    public String getColorIndependentSidebar() {
        return this.colorIndependentSidebar;
    }

    public void setColorIndependentSidebar(String colorIndependentSidebar) {
        this.colorIndependentSidebar = colorIndependentSidebar;
    }

    public HashMap<Byte, String> getColorDependentSidebar() {
        return this.colorDependentSidebar;
    }

    private static class ScoreTeam {
        private final String prefix;
        private final String suffix;
        private final String name;

        public ScoreTeam(String name, String prefix, String suffix) {
            this.prefix = prefix;
            this.suffix = suffix;
            this.name = name;
        }
    }
}
