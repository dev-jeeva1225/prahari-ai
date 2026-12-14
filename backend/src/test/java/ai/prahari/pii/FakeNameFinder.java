package ai.prahari.pii;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** A {@link NameFinder} that "finds" a fixed list of names wherever they appear, and counts calls. */
class FakeNameFinder implements NameFinder, AutoCloseable {

    private final List<String> names;
    final AtomicInteger calls = new AtomicInteger();
    volatile boolean closed;

    FakeNameFinder(String... names) {
        this.names = List.of(names);
    }

    @Override
    public Status status() {
        return Status.READY;
    }

    @Override
    public List<Span> find(String text) {
        calls.incrementAndGet();
        List<Span> out = new ArrayList<>();
        for (String name : names) {
            for (int i = text.indexOf(name); i >= 0; i = text.indexOf(name, i + name.length())) {
                out.add(new Span(i, i + name.length()));
            }
        }
        out.sort(java.util.Comparator.comparingInt(Span::start));
        return out;
    }

    @Override
    public void close() {
        closed = true;
    }
}
