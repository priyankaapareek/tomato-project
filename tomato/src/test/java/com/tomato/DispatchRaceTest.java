package com.tomato;

import com.tomato.dispatch.DispatchService;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class DispatchRaceTest extends TestSupport {

    private <T> List<T> inParallel(List<Callable<T>> tasks) throws Exception {
        try (var pool = Executors.newFixedThreadPool(16)) {
            List<T> results = new ArrayList<>();
            for (var future : pool.invokeAll(tasks)) results.add(future.get());
            return results;
        }
    }

    private long total(Map<Long, Long> load) {
        return load.values().stream().mapToLong(Long::longValue).sum();
    }

    @Test
    void sameIdempotencyKeyInParallelMakesOneOrder() throws Exception {
        World w = world(0, 1);
        List<Callable<Long>> tasks = Collections.nCopies(10, () -> createOrder(w, "race-key", 250).body().get("id").asLong());
        assertEquals(1, new HashSet<>(inParallel(tasks)).size());
    }

    @RepeatedTest(3)
    void neverTwoRidersPerOrderNorMoreThanCapacity() throws Exception {
        World w = world(4, 2);
        w.riders().forEach(r -> ping(w, r, 0.001));
        List<Long> orderIds = new ArrayList<>();
        for (int i = 0; i < 12; i++) orderIds.add(readyOrder(w));

        // many dispatchers on the same orders, racing with the real worker
        DispatchService dispatch = APP.getBean(DispatchService.class);
        List<Callable<Boolean>> storm = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            for (Long id : orderIds) {
                storm.add(() -> {
                    try {
                        dispatch.dispatch(id);
                        return true;
                    } catch (RuntimeException deadlockVictim) {
                        return false; // rolled back; the worker retries it
                    }
                });
            }
        }
        inParallel(storm);

        // riders keep hammering accept until every free slot is filled
        Map<Long, Long> load = Map.of();
        for (int round = 0; round < 50 && total(load) < 8; round++) {
            sleep(200);
            List<Callable<Integer>> accepts = new ArrayList<>();
            for (Actor rider : w.riders()) {
                for (JsonNode offer : offers(rider)) {
                    for (int i = 0; i < 3; i++) accepts.add(() -> accept(rider, offer).status());
                }
            }
            inParallel(accepts);
            load = orderIds.stream()
                    .map(id -> order(w, id).get("rider_id"))
                    .filter(rider -> !rider.isNull())
                    .collect(Collectors.groupingBy(JsonNode::asLong, Collectors.counting()));
        }

        assertEquals(8, total(load), "4 riders x 2 = 8 orders assigned");
        assertTrue(load.values().stream().allMatch(n -> n <= 2), "rider over capacity: " + load);
    }
}
