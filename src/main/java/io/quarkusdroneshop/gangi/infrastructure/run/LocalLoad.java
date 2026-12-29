package io.quarkusdroneshop.gangi.infrastructure.run;

import java.lang.management.ManagementFactory;
import java.util.Set;
import io.quarkusdroneshop.gangi.domain.load.Segment;
import io.quarkusdroneshop.gangi.domain.report.Judge;
import io.quarkusdroneshop.gangi.infrastructure.monitoring.Connections;

/** このプロセスで負荷を出す。区間は呼び出し側が Tally に開いてから渡す。 */
final class LocalLoad implements LoadSource {
    private final LoadGenerator generator;
    private final Tally tally;
    private final Judge judge;

    LocalLoad(LoadGenerator generator, Tally tally, Judge judge) {
        this.generator = generator;
        this.tally = tally;
        this.judge = judge;
    }

    @Override
    public void open(Segment segment, int stagger) {
        generator.setTarget(segment.users(), stagger);
    }

    @Override
    public void countSlowPending() {
        tally.addSlowPending(generator, judge);
    }

    @Override
    public void stop(boolean unanswered) {
        if (unanswered) {
            tally.addUnanswered(generator, judge);
        }
        generator.stop();
    }

    @Override
    public int pending() {
        return generator.pending();
    }

    @Override
    public Integer connections(Set<Integer> ports) {
        return Connections.open(ports);
    }

    @Override
    public double cpu() {
        return ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os
                ? os.getProcessCpuLoad() * 100 : 0;
    }
}
