package com.jianli.resumeagent.agent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.model.tool.DefaultToolExecutionEligibilityPredicate;
import org.springframework.ai.model.tool.ToolExecutionEligibilityPredicate;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 限制单次用户请求内「模型 ↔ 工具」循环轮次，避免无限 tool calling。
 * <p>
 * 计数规则：每次准备执行工具时 +1；达到上限后不再执行工具，交还当前模型响应。
 */
public class MaxRoundsToolExecutionEligibilityPredicate implements ToolExecutionEligibilityPredicate {

    private static final Logger log = LoggerFactory.getLogger(MaxRoundsToolExecutionEligibilityPredicate.class);

    private static final ThreadLocal<AtomicInteger> ROUNDS = new ThreadLocal<>();
    private static final ThreadLocal<AtomicBoolean> LIMIT_HIT = new ThreadLocal<>();
    private static final ThreadLocal<Integer> LIMIT = new ThreadLocal<>();

    private final ToolExecutionEligibilityPredicate delegate;
    private final int defaultMaxRounds;

    public MaxRoundsToolExecutionEligibilityPredicate(int defaultMaxRounds) {
        this(new DefaultToolExecutionEligibilityPredicate(), defaultMaxRounds);
    }

    public MaxRoundsToolExecutionEligibilityPredicate(ToolExecutionEligibilityPredicate delegate, int defaultMaxRounds) {
        this.delegate = delegate == null ? new DefaultToolExecutionEligibilityPredicate() : delegate;
        this.defaultMaxRounds = Math.max(1, defaultMaxRounds);
    }

    /** 每次用户对话开始时调用 */
    public static void begin(int maxRounds) {
        ROUNDS.set(new AtomicInteger(0));
        LIMIT_HIT.set(new AtomicBoolean(false));
        LIMIT.set(Math.max(1, maxRounds));
    }

    public static void clear() {
        ROUNDS.remove();
        LIMIT_HIT.remove();
        LIMIT.remove();
    }

    public static int currentRound() {
        AtomicInteger c = ROUNDS.get();
        return c == null ? 0 : c.get();
    }

    public static boolean wasLimitHit() {
        AtomicBoolean hit = LIMIT_HIT.get();
        return hit != null && hit.get();
    }

    public static int configuredLimit() {
        Integer lim = LIMIT.get();
        return lim == null ? 0 : lim;
    }

    @Override
    public boolean test(ChatOptions options, ChatResponse chatResponse) {
        boolean eligible = delegate.test(options, chatResponse);
        if (!eligible) {
            return false;
        }
        AtomicInteger counter = ROUNDS.get();
        if (counter == null) {
            // 未 begin 时仍保护：使用默认上限
            begin(defaultMaxRounds);
            counter = ROUNDS.get();
        }
        int limit = LIMIT.get() == null ? defaultMaxRounds : LIMIT.get();
        int next = counter.incrementAndGet();
        if (next > limit) {
            AtomicBoolean hit = LIMIT_HIT.get();
            if (hit != null) {
                hit.set(true);
            }
            log.warn("[AGENT] max tool rounds reached: round={} limit={} — stop further tool execution",
                    next, limit);
            return false;
        }
        log.info("[AGENT] tool round {}/{}", next, limit);
        return true;
    }
}
