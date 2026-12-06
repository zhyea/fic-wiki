package org.chobit.ficwiki.web;

import jakarta.servlet.http.HttpServletRequest;
import org.chobit.ficwiki.book.BookEnv;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * 产物预览：把当前书的 {@code dist/<code>/} 挂到 {@code /preview/site/} 下。
 *
 * <p>为什么不直接给 {@code file:///.../dist/index.html}：浏览器禁止从 http 页面跳转到 file:，
 * iframe 也会被拦，所以必须在 studio 同源下代理一层。这里手写读文件而不是注册
 * ResourceHandler，是为了目录能落回 index.html 并对越界路径显式拒绝。
 *
 * <p>注意：iframe 里的子资源请求不会再带 {@code ?book=}，靠的是切书时落的 Cookie ——
 * 这也是 {@link CurrentBook} 要写 Cookie 的原因之一。
 */
@Controller
public class PreviewController {

    private static final Logger log = LoggerFactory.getLogger(PreviewController.class);

    private static final String MOUNT = "/preview/site";
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private final CurrentBook currentBook;

    public PreviewController(CurrentBook currentBook) {
        this.currentBook = currentBook;
    }

    /**
     * 预览页兼生成入口：{@code POST /book/build} 跑完 build 会 302 回这里带 {@code ?built=1}，
     * 失败带 {@code ?error=}。所以这里要把两个提示参数接住并回显 —— 否则「点了生成没反应」。
     */
    @GetMapping("/preview")
    public String preview(@RequestParam(name = "built", required = false) String built,
                          @RequestParam(name = "error", required = false) String error,
                          HttpServletRequest request, Model model) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return "redirect:/workbench";
        }
        Path dist = book.paths().dist();
        Path index = dist.resolve("index.html");
        boolean ready = Files.isRegularFile(index);

        model.addAttribute("active", "preview");
        model.addAttribute("pageTitle", "生成站点");
        model.addAttribute("novelTitle", book.title());
        model.addAttribute("ready", ready);
        model.addAttribute("built", built);
        model.addAttribute("error", error);
        model.addAttribute("distPath", dist.toString());

        if (ready) {
            Stats stats = scan(dist);
            model.addAttribute("indexModified", lastModifiedText(index));
            model.addAttribute("fileCount", stats.files());
            model.addAttribute("totalSize", sizeLabel(stats.bytes()));
            model.addAttribute("newest", stats.newest() == null ? "—" : TS.format(stats.newest()));
        }
        return "preview";
    }

    private static String lastModifiedText(Path file) {
        try {
            return TS.format(Files.getLastModifiedTime(file).toInstant());
        } catch (IOException e) {
            return "—";
        }
    }

    @GetMapping({MOUNT, MOUNT + "/**"})
    public ResponseEntity<Resource> site(HttpServletRequest request) {
        BookEnv book = currentBook.resolve(request);
        if (book == null) {
            return ResponseEntity.notFound().build();
        }
        Path base = book.paths().dist().toAbsolutePath().normalize();
        String rel = relativePath(request.getRequestURI());

        Path target = base.resolve(rel).normalize();
        if (!target.startsWith(base)) {
            return ResponseEntity.status(403).build();
        }
        if (Files.isDirectory(target)) {
            target = target.resolve("index.html");
        }
        if (!Files.isRegularFile(target)) {
            return ResponseEntity.notFound().build();
        }

        MediaType type = MediaTypeFactory.getMediaType(target.getFileName().toString())
                .orElse(MediaType.APPLICATION_OCTET_STREAM);
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new FileSystemResource(target));
    }

    private static String relativePath(String uri) {
        String decoded = URLDecoder.decode(uri, StandardCharsets.UTF_8);
        if (!decoded.startsWith(MOUNT)) {
            return "index.html";
        }
        String rest = decoded.substring(MOUNT.length());
        while (rest.startsWith("/")) {
            rest = rest.substring(1);
        }
        return rest.isEmpty() ? "index.html" : rest;
    }

    private static Stats scan(Path dist) {
        try (Stream<Path> stream = Files.walk(dist)) {
            int[] files = {0};
            long[] bytes = {0};
            var newest = stream.filter(Files::isRegularFile)
                    .peek(p -> {
                        files[0]++;
                        try {
                            bytes[0] += Files.size(p);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    })
                    .map(p -> {
                        try {
                            return Files.getLastModifiedTime(p).toInstant();
                        } catch (IOException e) {
                            return null;
                        }
                    })
                    .filter(java.util.Objects::nonNull)
                    .max(Comparator.naturalOrder());
            return new Stats(files[0], bytes[0], newest.orElse(null));
        } catch (IOException | UncheckedIOException e) {
            log.warn("扫描 dist 失败: {}", e.getMessage());
            return new Stats(0, 0, null);
        }
    }

    private static String sizeLabel(long bytes) {
        if (bytes <= 0) {
            return "0 B";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format("%.1f KB", kb);
        }
        return String.format("%.1f MB", kb / 1024.0);
    }

    private record Stats(int files, long bytes, java.time.Instant newest) {
    }
}
