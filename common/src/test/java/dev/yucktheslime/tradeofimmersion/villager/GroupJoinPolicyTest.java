package dev.yucktheslime.tradeofimmersion.villager;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.DoubleSupplier;

import static org.junit.jupiter.api.Assertions.*;

class GroupJoinPolicyTest {
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID TARGET = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final UUID C = UUID.fromString("00000000-0000-0000-0000-00000000000c");

    private static final GroupJoinPolicy.Settings ON = new GroupJoinPolicy.Settings(true, 1, 0.35, 8.0, 45_000, 12_000);

    private static GroupJoinPolicy.Bystander by(UUID id, double d) {
        return new GroupJoinPolicy.Bystander(id, "N" + id.toString().substring(35), d, true, true, false, false);
    }

    private static DoubleSupplier seq(double... values) {
        Deque<Double> q = new ArrayDeque<>();
        for (double v : values) q.add(v);
        return () -> q.isEmpty() ? 0.99 : q.poll();
    }

    @Test
    void chanceRollDecides() {
        GroupJoinPolicy p = new GroupJoinPolicy();
        assertTrue(p.pick(PLAYER, Set.of(TARGET), List.of(by(A, 3)), ON, 0, false, seq(0.9)).isEmpty());
        assertEquals(List.of(A), ids(p.pick(PLAYER, Set.of(TARGET), List.of(by(A, 3)), ON, 0, false, seq(0.1, 0.5))));
    }

    @Test
    void excludesTargetSpeakerAndIneligible() {
        GroupJoinPolicy p = new GroupJoinPolicy();
        List<GroupJoinPolicy.Bystander> list = List.of(
                by(TARGET, 1),
                new GroupJoinPolicy.Bystander(A, "Asleep", 2, false, true, false, true),
                new GroupJoinPolicy.Bystander(B, "Inactive", 2, true, false, false, true),
                new GroupJoinPolicy.Bystander(C, "Busy", 2, true, true, true, true),
                by(UUID.randomUUID(), 20)); // out of radius
        assertTrue(p.pick(PLAYER, Set.of(PLAYER, TARGET), list, ON, 0, false, seq(0.0, 0.0, 0.0)).isEmpty());
    }

    @Test
    void mentionedBystanderSkipsTheRollButNotTheCaps() {
        GroupJoinPolicy p = new GroupJoinPolicy();
        GroupJoinPolicy.Bystander named = new GroupJoinPolicy.Bystander(B, "Tom", 6, true, true, false, true);
        List<GroupJoinPolicy.Bystander> got = p.pick(PLAYER, Set.of(TARGET), List.of(by(A, 1), named), ON, 0, false, seq(0.99));
        assertEquals(List.of(B), ids(got));
        p.markJoined(PLAYER, B, 0);
        // the conversation gap holds back even a named bystander
        assertTrue(p.pick(PLAYER, Set.of(TARGET), List.of(named), ON, 5_000, false, seq(0.0)).isEmpty());
        // after the gap, B is still on its own cooldown, A may join
        assertEquals(List.of(A), ids(p.pick(PLAYER, Set.of(TARGET), List.of(by(A, 1), named), ON, 20_000, false, seq(0.0, 0.0))));
        // after B's cooldown it can be picked again
        assertEquals(List.of(B), ids(p.pick(PLAYER, Set.of(TARGET), List.of(named), ON, 60_000, false, seq(0.99))));
    }

    @Test
    void maxPerLineAndEachExtraJoinerRollsAgain() {
        GroupJoinPolicy p = new GroupJoinPolicy();
        GroupJoinPolicy.Settings three = new GroupJoinPolicy.Settings(true, 3, 0.5, 8.0, 0, 0);
        List<GroupJoinPolicy.Bystander> list = List.of(by(A, 1), by(B, 2), by(C, 3));
        assertEquals(1, p.pick(PLAYER, Set.of(), list, three, 0, false, seq(0.1, 0.0, 0.9)).size());
        assertEquals(3, p.pick(PLAYER, Set.of(), list, three, 0, false, seq(0.1, 0.0, 0.1, 0.0, 0.1, 0.0)).size());
        GroupJoinPolicy.Settings big = new GroupJoinPolicy.Settings(true, 10, 1.0, 8.0, 0, 0);
        List<GroupJoinPolicy.Bystander> many = List.of(by(A, 1), by(B, 2), by(C, 3), by(UUID.randomUUID(), 4));
        assertEquals(3, p.pick(PLAYER, Set.of(), many, big, 0, false, seq(0, 0, 0, 0, 0, 0, 0, 0)).size()); // hard cap 3
    }

    @Test
    void offOrQueueBacklogMeansNobody() {
        GroupJoinPolicy p = new GroupJoinPolicy();
        GroupJoinPolicy.Settings off = new GroupJoinPolicy.Settings(false, 1, 1.0, 8.0, 0, 0);
        GroupJoinPolicy.Settings zero = new GroupJoinPolicy.Settings(true, 0, 1.0, 8.0, 0, 0);
        assertTrue(p.pick(PLAYER, Set.of(), List.of(by(A, 1)), off, 0, false, seq(0)).isEmpty());
        assertTrue(p.pick(PLAYER, Set.of(), List.of(by(A, 1)), zero, 0, false, seq(0)).isEmpty());
        assertTrue(p.pick(PLAYER, Set.of(), List.of(by(A, 1)), ON, 0, true, seq(0)).isEmpty());
        assertTrue(p.pick(PLAYER, Set.of(), List.of(), ON, 0, false, seq(0)).isEmpty());
    }

    @Test
    void closerBystandersAreLikelier() {
        List<GroupJoinPolicy.Bystander> list = List.of(by(A, 0), by(B, 7));
        // weights 1 and 1/8: the first 8/9 of the range picks A
        assertEquals(A, GroupJoinPolicy.weighted(list, 0.5).id());
        assertEquals(A, GroupJoinPolicy.weighted(list, 0.88).id());
        assertEquals(B, GroupJoinPolicy.weighted(list, 0.95).id());
    }

    @Test
    void mentions() {
        assertTrue(GroupJoinPolicy.mentions("What does Tom think?", "Tom Baker", List.of()));
        assertTrue(GroupJoinPolicy.mentions("ask grandpa", "Tom", List.of("Grandpa")));
        assertFalse(GroupJoinPolicy.mentions("tomorrow then", "Tom", List.of()));
        assertFalse(GroupJoinPolicy.mentions(null, "Tom", null));
    }

    @Test
    void silence() {
        for (String s : new String[]{null, "", "  ", "(silent)", "SILENT", "...", "…", "\"(silent)\"", "*stays silent*", "(says nothing)",
                "[keeps quiet]", "*listens*", "none", "pass"}) {
            assertTrue(GroupJoinPolicy.isSilent(s), String.valueOf(s));
        }
        for (String s : new String[]{"Silent? Me? Never.", "I'd say nothing beats fresh bread.", "Hello there!", "*laughs* Good one."}) {
            assertFalse(GroupJoinPolicy.isSilent(s), s);
        }
    }

    private static List<UUID> ids(List<GroupJoinPolicy.Bystander> l) {
        return l.stream().map(GroupJoinPolicy.Bystander::id).toList();
    }
}
