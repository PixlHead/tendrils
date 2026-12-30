package dev.tendrils.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

/** Crashes servers and the database connection at every step, and checks the books each time. */
class CrashTest {
    private static final Simulation.Script NOTHING = (step, sim) -> { };

    /** Six seconds that contain every step of several transfers, with saves at different moments. */
    private static Simulation scenario(Simulation.Script script) {
        MemoryDatabase db = new MemoryDatabase();
        Simulation sim = new Simulation(db::connect, script);
        for (int i = 0; i < 7; i++) sim.second(i, 100, 60, 25, i == 2 || i == 5, i == 3 || i == 5);
        sim.settle();
        check(sim, db);
        return sim;
    }

    private static void check(Simulation sim, MemoryDatabase db) {
        String state = "steps " + sim.steps + ", home " + sim.home.world.balances() + ", hub " + sim.hub.world.balances()
                + ", alerts " + sim.home.alerts + sim.hub.alerts;
        assertEquals(TransferEngine.Status.READY, sim.home.engine.status(), state);
        assertEquals(TransferEngine.Status.READY, sim.hub.engine.status(), state);
        assertTrue(db.frozen.isEmpty(), "frozen: " + db.frozen);
        assertEquals(0, sim.imbalance(), state);
        assertTrue(db.isEmpty(), "transfers never finished: " + state);
        assertTrue(sim.home.world.applied().isEmpty() && sim.hub.world.applied().isEmpty(), "IDs never removed");
    }

    @Test
    void withoutCrashes() {
        Simulation sim = scenario(NOTHING);
        assertTrue(sim.hub.world.balance(Simulation.USED) >= 300, "hardly anything arrived");
        assertTrue(sim.steps > 100, "the scenario is too short: " + sim.steps);
    }

    @Test
    void oneCrashAtEveryStep() {
        int steps = scenario(NOTHING).steps;
        for (int at = 0; at < steps; at++) {
            for (int who = 1; who <= 3; who++) scenario(crash(at, who));
        }
    }

    @Test
    void twoCrashesAtEveryPairOfSteps() {
        int steps = scenario(NOTHING).steps;
        for (int first = 0; first < steps; first++) {
            for (int second = first + 1; second < steps; second++) {
                for (int who = 0; who < 9; who++) {
                    Simulation.Script a = crash(first, 1 + who / 3), b = crash(second, 1 + who % 3);
                    scenario((step, sim) -> { a.before(step, sim); b.before(step, sim); });
                }
            }
        }
    }

    @Test
    void databaseFailsAtEveryCall() {
        for (int at = 0; at < 120; at++) {
            for (Simulation.Fault fault : Simulation.Fault.values()) {
                for (int length : new int[] {1, 2, 5}) scenario(fault(at, length, fault, NOTHING));
            }
        }
    }

    @Test
    void databaseFailsAndAServerCrashes() {
        int steps = scenario(NOTHING).steps;
        for (int call = 0; call < 100; call++) {
            for (int step = 0; step < steps; step++) {
                scenario(fault(call, 1, Simulation.Fault.AFTER_COMMIT, crash(step, 1 + (call + step) % 3)));
            }
        }
    }

    @Test
    void randomCrashesForALongTime() {
        for (int seed = 0; seed < 3_000; seed++) {
            Random random = new Random(seed);
            MemoryDatabase db = new MemoryDatabase();
            Simulation sim = new Simulation(db::connect, new Simulation.Script() {
                @Override
                public void before(int step, Simulation s) {
                    if (random.nextInt(150) == 0) s.home.crash();
                    if (random.nextInt(150) == 0) s.hub.crash();
                }

                @Override
                public Simulation.Fault fault(int call) {
                    int roll = random.nextInt(200);
                    return roll == 0 ? Simulation.Fault.BEFORE_COMMIT
                            : roll == 1 ? Simulation.Fault.AFTER_COMMIT : Simulation.Fault.NONE;
                }
            });
            for (int i = 0; i < 120; i++) {
                sim.second(i, random.nextInt(200), 1 + random.nextInt(150), random.nextInt(150),
                        random.nextInt(12) == 0, random.nextInt(12) == 0);
            }
            Simulation settled = new Simulation(db::connect, NOTHING);
            settled.home.disk = sim.home.disk;
            settled.hub.disk = sim.hub.disk;
            settled.home.boot();
            settled.hub.boot();
            settled.settle();
            check(settled, db);
            assertTrue(sim.home.crashes + sim.hub.crashes > 0);
        }
    }

    @Test
    void aFullHubDelaysPowerInsteadOfLosingIt() {
        MemoryDatabase db = new MemoryDatabase();
        Simulation sim = new Simulation(db::connect, NOTHING);
        for (int i = 0; i < 20; i++) sim.second(i, 300, 300, 0, false, false);
        assertTrue(sim.hub.world.balance(Simulation.LINK) <= Simulation.CAPACITY);
        assertFalse(db.isEmpty());
        assertTrue(sim.home.engine.inTransit(Simulation.LINK) > 0);
        sim.settle();
        check(sim, db);
    }

    private static Simulation.Script crash(int at, int who) {
        return (step, sim) -> {
            if (step != at) return;
            if ((who & 1) != 0) sim.home.crash();
            if ((who & 2) != 0) sim.hub.crash();
        };
    }

    private static Simulation.Script fault(int at, int length, Simulation.Fault fault, Simulation.Script also) {
        return new Simulation.Script() {
            @Override
            public void before(int step, Simulation sim) {
                also.before(step, sim);
            }

            @Override
            public Simulation.Fault fault(int call) {
                return call >= at && call < at + length ? fault : Simulation.Fault.NONE;
            }
        };
    }
}
