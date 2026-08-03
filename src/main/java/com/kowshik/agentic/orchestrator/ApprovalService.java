package com.kowshik.agentic.orchestrator;

/**
 * Human-in-the-loop control point. High-impact stages cannot proceed without an approval
 * decision, which is recorded in the audit log and decision lineage.
 */
public interface ApprovalService {

    Decision requestApproval(String stageId, String description, OrchestrationContext ctx);

    record Decision(boolean approved, String approver, String rationale) {}

    /** Non-interactive mode for automated demo runs; every request is recorded as auto-approved. */
    class AutoApproval implements ApprovalService {
        @Override
        public Decision requestApproval(String stageId, String description, OrchestrationContext ctx) {
            return new Decision(true, "auto-approver (demo mode)",
                    "Auto-approved for non-interactive run. In production this blocks on a human decision.");
        }
    }

    /** Interactive mode: blocks on stdin for a real human decision (run with --interactive). */
    class ConsoleApproval implements ApprovalService {
        @Override
        public Decision requestApproval(String stageId, String description, OrchestrationContext ctx) {
            System.out.printf("%n[APPROVAL REQUIRED] Stage %s: %s%nApprove? (y/n): ", stageId, description);
            try {
                int c = System.in.read();
                while (System.in.available() > 0) System.in.read();
                boolean ok = (c == 'y' || c == 'Y');
                return new Decision(ok, "console-user", ok ? "approved interactively" : "denied interactively");
            } catch (Exception e) {
                return new Decision(false, "console-user", "approval read failed: " + e.getMessage());
            }
        }
    }
}
