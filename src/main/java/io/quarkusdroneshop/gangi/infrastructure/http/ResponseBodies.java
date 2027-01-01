package io.quarkusdroneshop.gangi.infrastructure.http;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

/** 応答の本文の受け取り方。終わりの無い Server-Sent Events は、最後まで待たずに接続を閉じる。 */
final class ResponseBodies {

    private ResponseBodies() {}

    /** needBody は、本文で判定や値の取り出しをするとき。最初に届いた分だけを受け取る。 */
    static HttpResponse.BodyHandler<String> text(boolean needBody) {
        var whole = HttpResponse.BodyHandlers.ofString();
        return info -> info.headers().firstValue("content-type").orElse("").toLowerCase(Locale.ROOT)
                .startsWith("text/event-stream") ? new FirstEvent(needBody) : whole.apply(info);
    }

    private static final class FirstEvent implements HttpResponse.BodySubscriber<String> {
        private final boolean needBody;
        private final CompletableFuture<String> body = new CompletableFuture<>();
        private Flow.Subscription subscription;

        FirstEvent(boolean needBody) {
            this.needBody = needBody;
        }

        @Override
        public CompletionStage<String> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            if (needBody) {
                body.orTimeout(30, TimeUnit.SECONDS).whenComplete((text, error) -> s.cancel());
                s.request(1);
            } else {
                s.cancel();
                body.complete("");
            }
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            var out = new ByteArrayOutputStream();
            for (var buffer : buffers) {
                var bytes = new byte[buffer.remaining()];
                buffer.get(bytes);
                out.writeBytes(bytes);
            }
            if (out.size() == 0) {
                subscription.request(1);
                return;
            }
            body.complete(out.toString(StandardCharsets.UTF_8));
        }

        @Override
        public void onError(Throwable error) {
            body.completeExceptionally(error);
        }

        @Override
        public void onComplete() {
            body.complete("");
        }
    }
}
