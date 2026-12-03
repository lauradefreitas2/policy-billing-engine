package br.com.insurtech.policybilling.application.usecase;

import br.com.insurtech.policybilling.application.port.out.UnitOfWork;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Consumer;

public final class PolicyBatchProcessor {
    private final UnitOfWork unitOfWork;
    private final int batchSize;

    public PolicyBatchProcessor(UnitOfWork unitOfWork, int batchSize) {
        this.unitOfWork = java.util.Objects.requireNonNull(unitOfWork);
        if (batchSize < 1 || batchSize > 1000) throw new IllegalArgumentException("Invalid batch size");
        this.batchSize = batchSize;
    }

    public void process(BiFunction<UUID, Integer, List<UUID>> candidates, Consumer<UUID> action) {
        UUID cursor = null;
        RuntimeException failure = null;
        while (true) {
            List<UUID> ids = candidates.apply(cursor, batchSize);
            if (ids.isEmpty()) break;
            for (UUID id : ids) {
                try {
                    unitOfWork.run(() -> action.accept(id));
                } catch (RuntimeException ex) {
                    // Finish the page so one corrupt policy cannot starve all later policies.
                    if (failure == null) failure = ex;
                }
            }
            cursor = ids.getLast();
        }
        if (failure != null) throw failure;
    }
}

