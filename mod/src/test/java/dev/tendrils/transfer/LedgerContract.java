package dev.tendrils.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import java.util.function.BiFunction;

/** The crash scenarios, for running against a different database than the one in memory. */
public final class LedgerContract {
    public interface Check {
        void run() throws Exception;
    }

    private LedgerContract() {}

    private static void finish(Simulation sim, Check databaseIsEmpty, String what) throws Exception {
        sim.settle();
        assertEquals(TransferEngine.Status.READY, sim.home.engine.status(), what + sim.home.alerts);
        assertEquals(TransferEngine.Status.READY, sim.hub.engine.status(), what + sim.hub.alerts);
        assertEquals(0, sim.imbalance(), what);
        databaseIsEmpty.run();
    }

    private static Simulation run(BiFunction<String, String, Ledger> connect, Simulation.Script script) {
        Simulation sim = new Simulation(connect, script);
        for (int i = 0; i < 7; i++) sim.second(i, 100, 60, 25, i == 2 || i == 5, i == 3 || i == 5);
        return sim;
    }

    public static int oneCrashAtEveryStep(BiFunction<String, String, Ledger> connect, Check clear, Check empty) throws Exception {
        int steps = 1, runs = 0;
        for (int at = 0; at < steps; at++) {
            for (int who = 1; who <= 3; who++) {
                clear.run();
                int crashAt = at, crashWho = who;
                Simulation sim = run(connect, (step, s) -> {
                    if (step != crashAt) return;
                    if ((crashWho & 1) != 0) s.home.crash();
                    if ((crashWho & 2) != 0) s.hub.crash();
                });
                steps = Math.max(steps, sim.steps);
                finish(sim, empty, "crash of " + who + " at step " + at + ": ");
                runs++;
            }
        }
        assertTrue(steps > 100);
        return runs;
    }

    public static void random(BiFunction<String, String, Ledger> connect, Check clear, Check empty, int seeds) throws Exception {
        for (int seed = 0; seed < seeds; seed++) {
            clear.run();
            Random random = new Random(seed);
            Simulation sim = new Simulation(connect, new Simulation.Script() {
                @Override
                public void before(int step, Simulation s) {
                    if (random.nextInt(120) == 0) s.home.crash();
                    if (random.nextInt(120) == 0) s.hub.crash();
                }

                @Override
                public Simulation.Fault fault(int call) {
                    int roll = random.nextInt(150);
                    return roll == 0 ? Simulation.Fault.BEFORE_COMMIT
                            : roll == 1 ? Simulation.Fault.AFTER_COMMIT : Simulation.Fault.NONE;
                }
            });
            for (int i = 0; i < 60; i++) {
                sim.second(i, random.nextInt(200), 1 + random.nextInt(150), random.nextInt(150),
                        random.nextInt(8) == 0, random.nextInt(8) == 0);
            }
            finish(sim, empty, "seed " + seed + ": ");
        }
    }
}
