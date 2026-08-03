package com.kowshik.agentic.orchestrator;

/**
 * The unit of work an agent performs inside a stage. Agents read/write shared context,
 * produce artifacts, and record decisions. They never bypass gates or approvals.
 */
@FunctionalInterface
public interface AgentTask {

    AgentResult execute(OrchestrationContext ctx) throws Exception;

    record AgentResult(boolean success, String summary) {
        public static AgentResult ok(String summary) { return new AgentResult(true, summary); }
        public static AgentResult fail(String summary) { return new AgentResult(false, summary); }
    }
}
