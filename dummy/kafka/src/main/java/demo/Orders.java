package demo;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.FormParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

/** 注文を Kafka に流し、コンシューマーが処理した注文だけを読めるようにする、試験用のアプリ。 */
@ApplicationScoped
@Path("/")
public class Orders {
    private static final String BOOTSTRAP = "localhost:9092";
    private static final String TOPIC = "orders";
    private static final String GROUP = "dummy-orders";

    /** 1件の処理にかける時間と、処理せずに捨てる割合。/admin で変える。 */
    private volatile int delayMs;
    private volatile double dropPercent;
    private final Map<String, String> done = new ConcurrentHashMap<>();
    private KafkaProducer<String, String> producer;
    private Admin admin;

    public record Order(String item, Integer qty) {
    }

    void start(@Observes StartupEvent event) {
        Thread.ofPlatform().daemon().name("consumer").start(() -> {
            try {
                connect();
                consume();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    /** ブローカーの起動を待って、トピックを作る。 */
    private void connect() throws InterruptedException {
        admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, BOOTSTRAP));
        while (true) {
            try {
                admin.createTopics(List.of(new NewTopic(TOPIC, 3, (short) 1))).all().get();
                break;
            } catch (ExecutionException e) {
                if (e.getCause() instanceof TopicExistsException) {
                    break;
                }
                Thread.sleep(1000);
            }
        }
        var props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, BOOTSTRAP);
        producer = new KafkaProducer<>(props, new StringSerializer(), new StringSerializer());
    }

    private void consume() throws InterruptedException {
        var props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, BOOTSTRAP);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, GROUP);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        // 遅くしたときにも、処理した分がこまめにコミットされ、ラグに表れるようにする
        props.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 20);
        try (var consumer = new KafkaConsumer<>(props, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(TOPIC));
            while (true) {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    if (delayMs > 0) {
                        Thread.sleep(delayMs);
                    }
                    if (ThreadLocalRandom.current().nextDouble(100) >= dropPercent) {
                        done.put(record.key(), record.value());
                    }
                }
                consumer.commitAsync();
            }
        }
    }

    @POST
    @Path("api/orders")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response create(Order order) {
        if (producer == null) {
            return Response.status(503).build();
        }
        return Response.status(201).entity(Map.of("orderId", send(order.item(), order.qty()))).build();
    }

    private String send(String name, Integer count) {
        var id = UUID.randomUUID().toString();
        var item = name == null ? "A" : name.replaceAll("[^A-Za-z0-9_-]", "");
        int qty = count == null ? 1 : count;
        producer.send(new ProducerRecord<>(TOPIC, id,
                "{\"orderId\":\"" + id + "\",\"item\":\"" + item + "\",\"qty\":" + qty + ",\"status\":\"ready\"}"));
        return id;
    }

    /** 画面のフォームからの注文。結果のページに移る。 */
    @POST
    @Path("order")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    public Response submit(@FormParam("item") String item, @FormParam("qty") Integer qty) {
        if (producer == null) {
            return Response.status(503).build();
        }
        return Response.seeOther(URI.create("/order?id=" + send(item, qty))).build();
    }

    /** 注文の結果。処理されるまで、最大5秒待つ。 */
    @GET
    @Path("order")
    @Produces("text/html;charset=UTF-8")
    public String result(@QueryParam("id") String id) throws InterruptedException {
        var key = id == null ? "" : id.replaceAll("[^A-Za-z0-9-]", "");
        for (int i = 0; i < 50 && !done.containsKey(key); i++) {
            Thread.sleep(100);
        }
        var order = done.get(key);
        return """
                <!doctype html><html lang="ja"><meta charset="utf-8"><title>注文の結果</title>
                <body style="font-family:sans-serif;max-width:640px;margin:40px auto;line-height:1.7">
                <h1>注文の結果</h1>
                <p>注文番号 <code>%s</code></p>
                <p><strong>%s</strong></p>
                <pre style="background:#f2f4f7;padding:12px;white-space:pre-wrap">%s</pre>
                <p><a href="/">注文の画面に戻る</a></p></body></html>
                """.formatted(key, order == null ? "まだ処理されていません" : "処理されました", order == null ? "" : order);
    }

    @GET
    @Path("api/orders/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response find(@PathParam("id") String id) {
        var order = done.get(id);
        return order == null ? Response.status(404).build() : Response.ok(order).build();
    }

    /** ブラウザで開いたときの案内。 */
    @GET
    @Produces("text/html;charset=UTF-8")
    public String index() {
        return """
                <!doctype html><html lang="ja"><meta charset="utf-8"><title>Kafka の注文アプリ</title>
                <body style="font-family:sans-serif;max-width:640px;margin:40px auto;line-height:1.7">
                <h1>Kafka の注文アプリ（試験用）</h1>
                <p>受けた注文を Kafka の <code>orders</code> トピックに流し、処理した注文だけを読めるようにします。</p>
                <p>いまの設定：1件の処理 %d ミリ秒、欠落 %s%%、処理した注文 %d件</p>
                <h2>画面で注文する</h2>
                <form method="post" action="/order">
                <label>品目 <select name="item"><option>A</option><option>B</option></select></label>
                <label>数量 <input name="qty" type="number" min="1" value="1" style="width:5em"></label>
                <button>注文する</button></form>
                <h2>API を呼んで確かめる</h2>
                <p><label>品目 <select id="item"><option>A</option><option>B</option></select></label>
                <label>数量 <input id="qty" type="number" min="1" value="1" style="width:5em"></label>
                <button id="order">API で注文する</button></p>
                <p><label>注文番号 <input id="id" style="width:22em"></label> <button id="find">処理結果を見る</button></p>
                <pre id="out" role="status" style="background:#f2f4f7;padding:12px;white-space:pre-wrap"></pre>
                <script>
                const out = document.getElementById('out'), id = document.getElementById('id');
                const log = text => { out.textContent += text + '\\n'; };
                const find = async () => {
                  const res = await fetch('/api/orders/' + encodeURIComponent(id.value));
                  log('GET /api/orders/' + id.value + ' → HTTP ' + res.status + (res.ok ? ' ' + await res.text() : '（まだ処理されていません）'));
                  return res.ok;
                };
                document.getElementById('find').onclick = () => { out.textContent = ''; if (id.value) find(); };
                document.getElementById('order').onclick = async e => {
                  e.target.disabled = true;
                  out.textContent = '';
                  const started = Date.now();
                  const res = await fetch('/api/orders', {method: 'POST', headers: {'Content-Type': 'application/json'},
                    body: JSON.stringify({item: document.getElementById('item').value, qty: Number(document.getElementById('qty').value)})});
                  const text = await res.text();
                  log('POST /api/orders → HTTP ' + res.status + ' ' + text);
                  if (res.ok) {
                    id.value = JSON.parse(text).orderId;
                    // 処理されるまで、最大30秒待つ
                    while (!await find() && Date.now() - started < 30000) await new Promise(r => setTimeout(r, 1000));
                    const done = out.textContent.includes('"status"');
                    log(done ? '注文から処理の確認まで ' + (Date.now() - started) + ' ミリ秒' : '30秒待っても処理されませんでした（欠落か、処理の遅れ）');
                  }
                  e.target.disabled = false;
                };
                </script>
                <h2>そのほか</h2>
                <ul>
                <li><a href="/metrics">/metrics</a>　コンシューマーラグ（Gangi のテスト実行で指定する URL）</li>
                <li><a href="/admin?delayMs=100">遅くする（1件 100 ミリ秒）</a>　<a href="/admin?dropPercent=5">5%% 欠落させる</a></li>
                <li><a href="/admin?delayMs=0&dropPercent=0">元に戻す</a></li>
                </ul></body></html>
                """.formatted(delayMs, dropPercent, done.size());
    }

    /** Kafka Exporter と同じ名前のラグの指標。 */
    @GET
    @Path("metrics")
    @Produces(MediaType.TEXT_PLAIN)
    public String metrics() throws InterruptedException, ExecutionException {
        if (producer == null) {
            return "";
        }
        var committed = admin.listConsumerGroupOffsets(GROUP).partitionsToOffsetAndMetadata().get();
        var partitions = new ArrayList<TopicPartition>();
        for (int i = 0; i < 3; i++) {
            partitions.add(new TopicPartition(TOPIC, i));
        }
        var ends = admin.listOffsets(partitions.stream().collect(Collectors.toMap(p -> p, p -> OffsetSpec.latest())))
                .all().get();
        var out = new StringBuilder("# TYPE kafka_consumergroup_lag gauge\n");
        for (var p : partitions) {
            var offset = committed.get(p);
            long lag = ends.get(p).offset() - (offset == null ? 0 : offset.offset());
            out.append("kafka_consumergroup_lag{consumergroup=\"").append(GROUP).append("\",topic=\"").append(TOPIC)
                    .append("\",partition=\"").append(p.partition()).append("\"} ").append(Math.max(0, lag)).append('\n');
        }
        return out.toString();
    }

    /** 例: /admin?delayMs=50 で 1件 50 ミリ秒（毎秒およそ20件）、/admin?dropPercent=5 で 5% を欠落させる。 */
    @GET
    @Path("admin")
    @Produces(MediaType.APPLICATION_JSON)
    public Map<String, Object> admin(@QueryParam("delayMs") @DefaultValue("-1") int delay,
            @QueryParam("dropPercent") @DefaultValue("-1") double drop) {
        if (delay >= 0) {
            delayMs = Math.min(delay, 5000);
        }
        if (drop >= 0) {
            dropPercent = Math.min(drop, 100);
        }
        return Map.of("delayMs", delayMs, "dropPercent", dropPercent, "processed", done.size());
    }
}
