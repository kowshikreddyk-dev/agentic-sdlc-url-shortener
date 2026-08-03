#!/usr/bin/env bash
# Convenience runner for the agentic orchestration scenarios.
# Usage: ./run-scenarios.sh [greenfield|brownfield|ambiguous|all] [--interactive]
set -euo pipefail
mvn -q compile
java -cp target/classes com.kowshik.agentic.orchestrator.scenarios.Main "${1:-all}" "${@:2}"
