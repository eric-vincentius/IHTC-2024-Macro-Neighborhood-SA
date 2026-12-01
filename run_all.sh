#!/bin/bash

# ==========================================
# CONFIGURATION
# ==========================================

PIPELINE_LIMIT_SECONDS=600

# PA-ILS configuration
PA_MAX_SECONDS=540
PA_MINUTES=2
PAILS_SEED=1

# SA configuration
SA_SEED=1

# Reserve time for shutdown and output finalization
SA_SAFETY_MARGIN=5

RUN="run1"

START_INSTANCE=24
END_INSTANCE=24

# ==========================================
# DIRECTORIES
# ==========================================

INITIAL_DIR="initial_solutions/${RUN}"
INITIAL_LOG_DIR="initial_logs/${RUN}"

OUTPUT_DIR="final_solutions/${RUN}"
LOG_DIR="logs/${RUN}"

mkdir -p \
    "$INITIAL_DIR" \
    "$INITIAL_LOG_DIR" \
    "$OUTPUT_DIR" \
    "$LOG_DIR"

# ==========================================
# DEPENDENCY CHECK
# ==========================================

if ! command -v timeout >/dev/null 2>&1; then
    echo "ERROR: GNU timeout is required."
    exit 1
fi

if ! command -v mvn >/dev/null 2>&1; then
    echo "ERROR: Maven is not installed."
    exit 1
fi

# ==========================================
# COMPILATION
# ==========================================

echo
echo "=========================================="
echo "COMPILING PROJECT"
echo "=========================================="

if ! mvn clean compile; then
    echo "ERROR: Compilation failed."
    exit 1
fi

echo "Compilation successful."

# ==========================================
# COUNTERS
# ==========================================

SUCCESS=0
FAILED=0

PA_FAILED=0
SA_FAILED=0

PA_TIMEOUT_COUNT=0
SA_TIMEOUT_COUNT=0

BATCH_START=$SECONDS

# ==========================================
# MAIN PIPELINE
# ==========================================

for i in $(seq "$START_INSTANCE" "$END_INSTANCE"); do

    INSTANCE=$(printf "i%02d" "$i")

    DATASET="dataset/${INSTANCE}.json"

    INITIAL="${INITIAL_DIR}/${INSTANCE}.json"
    INITIAL_LOG="${INITIAL_LOG_DIR}/${INSTANCE}.csv"

    OUTPUT="${OUTPUT_DIR}/${INSTANCE}.json"
    RESULT="${LOG_DIR}/${INSTANCE}_result_summary.json"
    LOG="${LOG_DIR}/${INSTANCE}_log.csv"

    INSTANCE_START=$SECONDS

    echo
    echo "=========================================="
    echo "RUNNING ${INSTANCE}"
    echo "Pipeline: PA-ILS -> SA"
    echo "Total time limit: ${PIPELINE_LIMIT_SECONDS} seconds"
    echo "=========================================="

    # ======================================
    # CHECK DATASET
    # ======================================

    if [ ! -s "$DATASET" ]; then
        echo "FAILED: Dataset not found: $DATASET"
        ((FAILED++))
        continue
    fi

    # ======================================
    # REMOVE PREVIOUS OUTPUTS
    # ======================================

    rm -f "$INITIAL" "$INITIAL_LOG"
    rm -f "$OUTPUT" "$RESULT" "$LOG"

    # ======================================
    # PHASE 1: PA-ILS
    # ======================================

    echo
    echo "=========================================="
    echo "[PHASE 1] INITIAL SOLUTION - PA-ILS"
    echo "=========================================="

    echo "Maximum time : ${PA_MAX_SECONDS} seconds"
    echo "Runner limit : ${PA_MINUTES} minutes"
    echo "Seed         : ${PAILS_SEED}"

    PA_EXEC_ARGS="${DATASET} ${PA_MINUTES} ${INITIAL} ${INITIAL_LOG} ${PAILS_SEED}"

    PA_START=$SECONDS

    timeout \
        --signal=TERM \
        --kill-after=2s \
        "${PA_MAX_SECONDS}s" \
        mvn exec:java \
        "-Dexec.mainClass=IHTP_InitialSolutionRunner" \
        "-Dexec.args=${PA_EXEC_ARGS}"

    PA_STATUS=$?
    PA_RUNTIME=$((SECONDS - PA_START))

    # ======================================
    # CHECK PA-ILS RESULT
    # ======================================

    if [ "$PA_STATUS" -ne 0 ] || [ ! -s "$INITIAL" ]; then

        echo
        echo "FAILED: PA-ILS for ${INSTANCE}"
        echo "PA status : ${PA_STATUS}"
        echo "PA runtime: ${PA_RUNTIME} seconds"

        if [ "$PA_STATUS" -eq 124 ] || [ "$PA_STATUS" -eq 137 ]; then
            ((PA_TIMEOUT_COUNT++))
        else
            echo "Reason: PA-ILS execution error"
        fi

        ((PA_FAILED++))
        ((FAILED++))

        continue
    fi

    echo "PA-ILS completed successfully."
    echo "Initial solution: ${INITIAL}"
    echo "PA runtime: ${PA_RUNTIME} seconds"

    # ======================================
    # CALCULATE REMAINING TIME
    # ======================================

    INSTANCE_ELAPSED=$((SECONDS - INSTANCE_START))

    REMAINING=$((PIPELINE_LIMIT_SECONDS - INSTANCE_ELAPSED))

    SA_SECONDS=$((REMAINING - SA_SAFETY_MARGIN))

    echo
    echo "=========================================="
    echo "[TIME BUDGET]"
    echo "=========================================="

    echo "Pipeline limit : ${PIPELINE_LIMIT_SECONDS} seconds"
    echo "Elapsed time   : ${INSTANCE_ELAPSED} seconds"
    echo "Remaining time : ${REMAINING} seconds"
    echo "Safety margin  : ${SA_SAFETY_MARGIN} seconds"
    echo "SA budget      : ${SA_SECONDS} seconds"

    # ======================================
    # CHECK REMAINING TIME
    # ======================================

    if [ "$SA_SECONDS" -le 0 ]; then

        echo "FAILED: Insufficient time remaining for SA."

        ((SA_FAILED++))
        ((FAILED++))

        continue
    fi

    # ======================================
    # PHASE 2: SA OPTIMIZATION
    # ======================================

    echo
    echo "=========================================="
    echo "[PHASE 2] SOLUTION OPTIMIZATION - SA"
    echo "=========================================="

    echo "SA time budget: ${SA_SECONDS} seconds"
    echo "Seed          : ${SA_SEED}"

    SA_EXEC_ARGS="--instance ${DATASET} --initial-solution ${INITIAL} --output ${OUTPUT} --result ${RESULT} --log ${LOG} --seconds ${SA_SECONDS} --seed ${SA_SEED}"

    SA_START=$SECONDS

    timeout \
        --signal=TERM \
        --kill-after=2s \
        "${SA_SECONDS}s" \
        mvn exec:java \
        "-Dexec.mainClass=UnifiedSimulatedAnnealing" \
        "-Dexec.args=${SA_EXEC_ARGS}"

    SA_STATUS=$?
    SA_RUNTIME=$((SECONDS - SA_START))

    # ======================================
    # INSTANCE RESULT
    # ======================================

    INSTANCE_RUNTIME=$((SECONDS - INSTANCE_START))

    echo
    echo "=========================================="
    echo "INSTANCE RESULT: ${INSTANCE}"
    echo "=========================================="

    echo "PA-ILS runtime : ${PA_RUNTIME} seconds"
    echo "SA runtime     : ${SA_RUNTIME} seconds"
    echo "Total runtime  : ${INSTANCE_RUNTIME} seconds"

    if [ "$SA_STATUS" -eq 0 ] && [ -s "$OUTPUT" ]; then

        echo
        echo "SUCCESS: ${INSTANCE}"
        echo "Final solution: ${OUTPUT}"

        ((SUCCESS++))

    else

        echo
        echo "FAILED: SA for ${INSTANCE}"
        echo "SA status: ${SA_STATUS}"

        if [ "$SA_STATUS" -eq 124 ] || [ "$SA_STATUS" -eq 137 ]; then
            ((SA_TIMEOUT_COUNT++))
        else
            echo "Reason: SA execution error"
        fi

        ((SA_FAILED++))
        ((FAILED++))

    fi

done

# ==========================================
# BATCH SUMMARY
# ==========================================

BATCH_RUNTIME=$((SECONDS - BATCH_START))

echo
echo "=========================================="
echo "PA-ILS -> SA COMPLETED"
echo "=========================================="

echo "Successful       : ${SUCCESS}"
echo "Failed           : ${FAILED}"

echo "PA-ILS failures  : ${PA_FAILED}"
echo "SA failures      : ${SA_FAILED}"

echo "PA-ILS timeouts  : ${PA_TIMEOUT_COUNT}"
echo "SA timeouts      : ${SA_TIMEOUT_COUNT}"

echo "Total runtime    : ${BATCH_RUNTIME} seconds"

echo "=========================================="

if [ "$FAILED" -gt 0 ]; then
    exit 1
fi

exit 0
