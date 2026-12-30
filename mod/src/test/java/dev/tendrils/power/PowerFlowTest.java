package dev.tendrils.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tendrils.transfer.Transfer;
import dev.tendrils.transfer.TwoServers;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Power on two simulated servers, without Minecraft or Powah. */
class PowerFlowTest {
    private static final UUID ALEX = new UUID(1, 1);
    private static final String LINK = PowerFlow.link(ALEX);
    private static final long RATE = 100;

    private static final class FakePort implements PowerPort {
        final Map<UUID, Long> stored = new HashMap<>(), capacity = new HashMap<>(), moved = new HashMap<>();

        /** What Powah's file has in it if it's written now. */
        FakePort copy() {
            FakePort p = new FakePort();
            p.stored.putAll(stored);
            p.capacity.putAll(capacity);
            p.moved.putAll(moved);
            return p;
        }

        @Override
        public long moved(UUID p) {
            return moved.getOrDefault(p, 0L);
        }

        @Override
        public long stored(UUID p) {
            return stored.getOrDefault(p, 0L);
        }

        @Override
        public long room(UUID p) {
            return capacity.getOrDefault(p, 0L) - stored(p);
        }

        @Override
        public void ensureCapacity(UUID p, long c) {
            capacity.merge(p, c, Math::max);
        }

        @Override
        public void take(UUID p, long amount) {
            assertTrue(amount > 0 && amount <= stored(p));
            stored.merge(p, -amount, Long::sum);
            moved.merge(p, amount, Long::sum);
        }

        @Override
        public void put(UUID p, long amount) {
            assertTrue(amount > 0 && amount <= room(p));
            stored.merge(p, amount, Long::sum);
            moved.merge(p, amount, Long::sum);
        }
    }

    private FakePort homePort = new FakePort(), hubPort = new FakePort();
    private final TwoServers net = new TwoServers();
    private PowerFlow home = new PowerFlow(net.homeWorld(), homePort, false, m -> { }), hub = new PowerFlow(net.hubWorld(), hubPort, true, m -> { });

    PowerFlowTest() {
        net.homeEndpoint = home.endpoint();
        net.hubEndpoint = hub.endpoint();
        homePort.stored.put(ALEX, 10_000L);
        net.second();
    }

    private void second() {
        home.send(ALEX, net.home(), "hub", RATE);
        net.second();
        hub.receive();
    }

    private long everywhere() {
        return homePort.stored(ALEX) + net.homeWorld().balance(LINK) + net.home().inTransit(LINK)
                + net.hubWorld().balance(LINK) + hubPort.stored(ALEX);
    }

    @Test
    void neverFasterThanTheLimit() {
        hub.prepare(ALEX, RATE, 100_000);
        for (int i = 1; i <= 30; i++) {
            second();
            assertTrue(hubPort.stored(ALEX) <= i * RATE, "second " + i + ": " + hubPort.stored(ALEX));
        }
        assertTrue(hubPort.stored(ALEX) >= 27 * RATE, "too slow: " + hubPort.stored(ALEX));
    }

    @Test
    void aChannelWithoutCapacityGetsNothingAndLosesNothing() {
        for (int i = 0; i < 30; i++) second();
        assertEquals(0, hubPort.stored(ALEX));
        assertTrue(homePort.stored(ALEX) >= 10_000 - 7 * RATE, "kept sending into nothing: " + homePort.stored(ALEX));
        hub.prepare(ALEX, RATE, 100_000);
        for (int i = 0; i < 120; i++) second();
        net.second();
        assertEquals(10_000, hubPort.stored(ALEX));
    }

    @Test
    void aFullHubKeepsPowerAtHome() {
        hub.prepare(ALEX, RATE, 500);
        for (int i = 0; i < 50; i++) second();
        assertEquals(500, hubPort.stored(ALEX));
        assertTrue(homePort.stored(ALEX) >= 10_000 - 500 - 7 * RATE);
        net.second();
        assertEquals(10_000, everywhere());
    }

    @Test
    void theBufferNeverGetsSmaller() {
        hubPort.capacity.put(ALEX, 1_000_000L);        // the player added extenders in the hub
        hub.prepare(ALEX, RATE, 500);
        assertEquals(1_000_000, hubPort.room(ALEX));
    }

    /** The server dies when only one of the two files of its second save has been written. */
    @Test
    void aCrashBetweenTheTwoFilesLosesAndDoublesNothing() {
        for (boolean isHub : new boolean[] {false, true}) {
            for (boolean newPower : new boolean[] {false, true}) {
                for (boolean newLedger : new boolean[] {false, true}) {
                    PowerFlowTest t = new PowerFlowTest();
                    t.crashBetweenFiles(isHub, newPower, newLedger);
                }
            }
        }
    }

    private void crashBetweenFiles(boolean isHub, boolean newPower, boolean newLedger) {
        String what = (isHub ? "hub" : "home") + ", new power file: " + newPower + ", new ledger: " + newLedger;
        hub.prepare(ALEX, RATE, 100_000);
        for (int i = 0; i < 10; i++) second();
        FakePort oldPort = (isHub ? hubPort : homePort).copy();
        var oldLedger = net.save(isHub);
        for (int i = 0; i < 20; i++) second();
        FakePort port = newPower ? (isHub ? hubPort : homePort).copy() : oldPort;
        net.restart(isHub, newLedger ? net.save(isHub) : oldLedger);
        if (isHub) {
            hubPort = port;
            hub = new PowerFlow(net.hubWorld(), port, true, m -> { });
            net.hubEndpoint = hub.endpoint();
        } else {
            homePort = port;
            home = new PowerFlow(net.homeWorld(), port, false, m -> { });
            net.homeEndpoint = home.endpoint();
        }
        net.second();
        for (int i = 0; i < 150; i++) second();
        net.second();
        assertEquals(10_000, everywhere(), what);
        assertEquals(10_000, hubPort.stored(ALEX), what);
    }

    /** Someone deleted Powah's file. What's in the ledger mustn't turn into free power. */
    @Test
    void aMissingPowerFileMakesNoPower() {
        hub.prepare(ALEX, RATE, 100_000);
        for (int i = 0; i < 20; i++) second();
        long before = net.hubWorld().balance(LINK);
        hubPort = new FakePort();
        hub = new PowerFlow(net.hubWorld(), hubPort, true, m -> { });
        hub.prepare(ALEX, RATE, 100_000);
        hub.receive();
        assertEquals(before, net.hubWorld().balance(LINK) + hubPort.stored(ALEX));
        for (int i = 0; i < 150; i++) second();
        assertTrue(hubPort.stored(ALEX) <= 8_100, "power came from nowhere: " + hubPort.stored(ALEX));
    }

    @Test
    void aDebtIsPaidBeforeAnythingIsSent() {
        hub.prepare(ALEX, RATE, 100_000);
        // What a crash leaves behind: 250 already sent, but back in the world.
        assertTrue(net.homeEndpoint.retake(new Transfer(UUID.randomUUID(), LINK, "home-1", "hub", "energy", 250)));
        assertEquals(-250, net.homeWorld().balance(LINK));
        second();
        assertEquals(10_000 - 350, homePort.stored(ALEX));
        for (int i = 0; i < 150; i++) second();
        net.second();
        assertEquals(10_000 - 250, hubPort.stored(ALEX));
        assertEquals(0, net.homeWorld().balance(LINK));
    }
}
