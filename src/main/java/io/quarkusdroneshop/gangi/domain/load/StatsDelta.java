package io.quarkusdroneshop.gangi.domain.load;

/** 前に取り出してからの集計。応答時間は分布のまま（圧縮した HdrHistogram）運び、足し合わせられるようにする。 */
public record StatsDelta(byte[] histogram, long requests, long errors) {
}
