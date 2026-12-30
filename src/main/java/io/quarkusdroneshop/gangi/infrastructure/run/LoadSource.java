package io.quarkusdroneshop.gangi.infrastructure.run;

import java.util.Set;
import io.quarkusdroneshop.gangi.domain.load.Segment;

/** 負荷を出すところ。このプロセスか、負荷エージェントの Pod。 */
interface LoadSource {
    /** 新しい区間を始める。増えた仮想ユーザーは stagger ミリ秒の中にずらして始める。 */
    void open(Segment segment, int stagger);

    /** 今の区間に、目標時間を超えても返らない分を数える。 */
    void countSlowPending();

    /** unanswered なら、返っていない分を送った段に数えてから止める。 */
    void stop(boolean unanswered);

    /** 停止の後、負荷エージェントの到達確認が終わるまで待って、結果を取り込む。 */
    default void awaitChecks() throws InterruptedException {
    }

    /** 応答待ちの件数。 */
    int pending();

    /** 対象への接続数。調べられない環境では null。 */
    Integer connections(Set<Integer> ports);

    /** 負荷をかける側の CPU 使用率（%）。複数なら最大。 */
    double cpu();

    /** 負荷エージェントと通信できなくなった理由。問題がなければ null。 */
    default String lost() {
        return null;
    }
}
