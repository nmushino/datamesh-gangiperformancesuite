package io.quarkusdroneshop.gangi.domain.monitoring;

/** 1秒あたりのバイト数。 */
public record IoStat(String pod, long readAvg, long readMax, long writeAvg, long writeMax) {
}
