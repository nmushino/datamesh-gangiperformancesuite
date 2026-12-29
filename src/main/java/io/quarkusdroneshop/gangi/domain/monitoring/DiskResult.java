package io.quarkusdroneshop.gangi.domain.monitoring;

import java.util.List;

public record DiskResult(String name, String namespace, List<VolumeStat> volumes, List<IoStat> io,
        Double maxUsedPercent, boolean passed, String error) {
}
