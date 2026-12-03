package br.com.insurtech.policybilling.application.usecase;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class PolicyBatchProcessorTest {
    @Test void failureDoesNotStarveLaterPagesAndIsReportedAfterProcessing() {
        var ids = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var processed = new ArrayList<UUID>();
        var cursors = new ArrayList<UUID>();
        var failure = new IllegalStateException("bad policy");
        var batch = new PolicyBatchProcessor(Runnable::run, 2);
        assertThatThrownBy(() -> batch.process((after, limit) -> {
            assertThat(limit).isEqualTo(2);
            cursors.add(after);
            if (after == null) return ids.subList(0, 2);
            if (after.equals(ids.get(1))) return ids.subList(2, 3);
            return List.of();
        }, id -> {
            processed.add(id);
            if (id.equals(ids.getFirst())) throw failure;
        })).isSameAs(failure);
        assertThat(processed).containsExactlyElementsOf(ids);
        assertThat(cursors).containsExactly(null, ids.get(1), ids.get(2));
    }
}
