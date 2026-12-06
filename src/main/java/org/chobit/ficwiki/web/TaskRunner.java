package org.chobit.ficwiki.web;

import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * studio 里的长任务执行器：AI 抽取、归并这类分钟级动作不能压在 HTTP 请求上。
 *
 * <p>为什么必须异步：`extract` 单章就要几十秒、整本几十分钟，同步跑必然撞上浏览器/网关超时，
 * 用户看到的是「一直转圈然后 502」，进程还在默默跑。异步 + 状态页至少能看见它在干什么。
 *
 * <p><b>单线程</b>：本地工具只有一个人在用，两个任务并发写同一本书只会互相踩。当前有任务在跑时
 * 新的提交直接拒绝，并把在跑的那个 id 交回去，页面上告诉用户「等它跑完」。
 *
 * <p>输出靠命令自己的 {@code PrintStream}（{@code run(args, out)} 重载），不接管 {@code System.out} ——
 * 全局重定向会影响同一进程里其它线程，本地工具也不该有这种隐式副作用。
 * 日志按行保留最近 {@link #MAX_LINES} 行；超了丢最旧的，页面会标出来。
 */
@Component
public class TaskRunner {

    /** 页面只显示最近这些行；再多的历史对「它现在在干什么」没有帮助。 */
    public static final int MAX_LINES = 400;

    /** 保留最近多少个任务（含已完成的），够翻回去看上次为什么失败。 */
    public static final int MAX_TASKS = 20;

    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    public enum State {
        RUNNING, DONE, FAILED;

        public boolean running() {
            return this == RUNNING;
        }
    }

    /** 任务快照：给页面用的不可变视图。 */
    public record Snapshot(String id, String label, String bookCode, State state, int exitCode,
                           Instant startedAt, Instant finishedAt,
                           List<String> lines, int droppedLines) {

        public boolean running() {
            return state == State.RUNNING;
        }

        public String statusText() {
            return switch (state) {
                case RUNNING -> "运行中";
                case DONE -> exitCode == 0 ? "完成" : "完成（退出码 " + exitCode + "）";
                case FAILED -> "异常退出";
            };
        }

        /** 时间在页面上一律转成本地时间串：{@code Instant} 原样输出是 ISO-Z，人得自己换算。 */
        public String startedAtText() {
            return TS.format(startedAt);
        }

        public String finishedAtText() {
            return finishedAt == null ? "—" : TS.format(finishedAt);
        }

        /** 已耗时；运行中的任务每次刷新都会重算，页面上的秒数会自己走。 */
        public String durationText() {
            Instant end = finishedAt == null ? Instant.now() : finishedAt;
            long seconds = Math.max(0, Duration.between(startedAt, end).getSeconds());
            if (seconds < 60) {
                return seconds + " 秒";
            }
            return (seconds / 60) + " 分 " + (seconds % 60) + " 秒";
        }
    }

    /** 提交结果：被拒绝时 {@code task} 是当前在跑的那个，方便页面直接给链接。 */
    public record SubmitResult(boolean accepted, Snapshot task) {
    }

    private final ExecutorService pool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "studio-task");
        t.setDaemon(true);
        return t;
    });

    private final AtomicInteger seq = new AtomicInteger();

    /** id → 任务。按提交顺序保存，超量时从最旧的已完成任务开始淘汰。 */
    private final Map<String, Job> jobs = new LinkedHashMap<>();

    /**
     * 提交一个任务。{@code body} 拿到的是任务专属的输出流，直接写就是页面上的日志。
     * 返回的整数是退出码（0 成功）。
     */
    public synchronized SubmitResult submit(String label, String bookCode,
                                            Function<PrintStream, Integer> body) {
        Job running = jobs.values().stream().filter(j -> j.state.running()).findFirst().orElse(null);
        if (running != null) {
            return new SubmitResult(false, running.snapshot());
        }

        Job job = new Job("t" + seq.incrementAndGet(), label, bookCode);
        jobs.put(job.id, job);
        evictOld();

        pool.execute(() -> {
            job.start();
            int code;
            try (PrintStream out = job.stream()) {
                code = body.apply(out);
                out.flush();
            } catch (RuntimeException e) {
                job.append("任务异常: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                code = -1;
            }
            job.finish(code);
        });

        return new SubmitResult(true, job.snapshot());
    }

    public synchronized List<Snapshot> recent() {
        List<Snapshot> out = new ArrayList<>(jobs.size());
        for (Job job : jobs.values()) {
            out.add(job.snapshot());
        }
        return out;
    }

    public synchronized Snapshot find(String id) {
        Job job = jobs.get(id);
        return job == null ? null : job.snapshot();
    }

    /** 当前在跑的任务，没有则 null。 */
    public synchronized Snapshot running() {
        return jobs.values().stream()
                .filter(j -> j.state.running())
                .map(Job::snapshot)
                .findFirst().orElse(null);
    }

    private void evictOld() {
        while (jobs.size() > MAX_TASKS) {
            String oldest = jobs.values().stream()
                    .filter(j -> !j.state.running())
                    .map(j -> j.id)
                    .findFirst().orElse(null);
            if (oldest == null) {
                return;
            }
            jobs.remove(oldest);
        }
    }

    /** 单个任务的内部状态。所有字段都在 this 锁上改，snapshot 也在锁内取。 */
    private static final class Job {

        private final String id;
        private final String label;
        private final String bookCode;
        private final Deque<String> lines = new ArrayDeque<>();
        private final Instant startedAt = Instant.now();
        private int droppedLines;
        private State state = State.RUNNING;
        private int exitCode = -1;
        private Instant finishedAt;
        private LineStream stream;

        private Job(String id, String label, String bookCode) {
            this.id = id;
            this.label = label;
            this.bookCode = bookCode;
        }

        private void start() {
            synchronized (this) {
                state = State.RUNNING;
            }
        }

        private PrintStream stream() {
            synchronized (this) {
                stream = new LineStream(this::appendLine);
                return new PrintStream(stream, true, StandardCharsets.UTF_8);
            }
        }

        private void appendLine(String line) {
            synchronized (this) {
                lines.addLast(line);
                while (lines.size() > MAX_LINES) {
                    lines.removeFirst();
                    droppedLines++;
                }
            }
        }

        private void append(String line) {
            appendLine(line);
        }

        private void finish(int code) {
            synchronized (this) {
                exitCode = code;
                state = code == 0 ? State.DONE : State.FAILED;
                finishedAt = Instant.now();
            }
        }

        private synchronized Snapshot snapshot() {
            return new Snapshot(id, label, bookCode, state, exitCode, startedAt, finishedAt,
                    List.copyOf(lines), droppedLines);
        }
    }

    /**
     * 按行切分的输出流。中文是多字节，不能按字符流硬切 —— 这里只在字节里找 {@code \n}，
     * 再整行按 UTF-8 解码。
     */
    private static final class LineStream extends OutputStream {

        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        private final java.util.function.Consumer<String> sink;

        private LineStream(java.util.function.Consumer<String> sink) {
            this.sink = sink;
        }

        @Override
        public synchronized void write(int b) {
            if (b == '\n') {
                flushLine();
            } else if (b != '\r') {
                buf.write(b);
            }
        }

        @Override
        public synchronized void write(byte[] bytes, int off, int len) {
            for (int i = off; i < off + len; i++) {
                write(bytes[i]);
            }
        }

        @Override
        public synchronized void flush() {
            if (buf.size() > 0) {
                flushLine();
            }
        }

        private void flushLine() {
            sink.accept(buf.toString(StandardCharsets.UTF_8));
            buf.reset();
        }
    }
}
