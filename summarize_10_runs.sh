
#!/usr/bin/env bash

BASE_DIR="validator_logs"
OUTPUT_FILE="batch_output/10_runs_summary.csv"

mkdir -p "$(dirname "$OUTPUT_FILE")"

# CSV header
printf "Instance" > "$OUTPUT_FILE"

for run in {1..10}; do
    printf ",Run%d" "$run" >> "$OUTPUT_FILE"
done

printf "\n" >> "$OUTPUT_FILE"

# Loop instances i01 to i30
for i in {1..30}; do
    instance=$(printf "i%02d" "$i")

    printf "%s" "$instance" >> "$OUTPUT_FILE"

    # Loop runs 1 to 9
    for run in {1..10}; do
        file="$BASE_DIR/run${run}/${instance}_validator.txt"

        if [[ -f "$file" ]]; then
            cost=$(awk -F '=' '
                /^[[:space:]]*Total cost[[:space:]]*=/ {
                    gsub(/[[:space:]]/, "", $2)
                    value = $2
                }
                END {
                    if (value != "") print value
                }
            ' "$file")

            if [[ -n "$cost" ]]; then
                printf ",%s" "$cost" >> "$OUTPUT_FILE"
            else
                printf ",NA" >> "$OUTPUT_FILE"
            fi
        else
            printf ",NA" >> "$OUTPUT_FILE"
        fi
    done

    printf "\n" >> "$OUTPUT_FILE"
done

echo "Extraction completed!"
echo "Output: $OUTPUT_FILE"
