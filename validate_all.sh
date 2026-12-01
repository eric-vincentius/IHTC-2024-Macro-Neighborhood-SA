mkdir -p ./batch_output/validator_logs

summary="./batch_output/validator_summary.csv"

echo "instance,instance_file,solution_file,exit_code,status,log_file" > "$summary"

for number in $(seq -w 1 30); do
  instance="i${number}"
  instance_file="./dataset/${instance}.json"
  solution_file="./final_solutions/run1/${instance}.json"
  log_file="./validator_logs/run1/${instance}_validator.txt"

  echo "========================================"
  echo "Validating ${instance}..."
  echo "Instance : ${instance_file}"
  echo "Solution : ${solution_file}"

  if [[ ! -f "$instance_file" ]]; then
    echo "ERROR: Instance file not found" > "$log_file"
    echo "${instance},${instance_file},${solution_file},,INSTANCE_NOT_FOUND,${log_file}" >> "$summary"
    echo "[ERROR] Instance tidak ditemukan"
    continue
  fi

  if [[ ! -f "$solution_file" ]]; then
    echo "ERROR: Solution file not found" > "$log_file"
    echo "${instance},${instance_file},${solution_file},,SOLUTION_NOT_FOUND,${log_file}" >> "$summary"
    echo "[ERROR] Solution tidak ditemukan"
    continue
  fi

  ./validator/IHTP_Validator.exe \
    "$instance_file" \
    "$solution_file" \
    verbose > "$log_file" 2>&1

  validator_exit=$?

  if [[ $validator_exit -eq 0 ]]; then
    status="SUCCESS"
    echo "[OK] ${instance} selesai divalidasi"
  else
    status="VALIDATOR_ERROR"
    echo "[ERROR] ${instance}, exit code ${validator_exit}"
  fi

  echo "${instance},${instance_file},${solution_file},${validator_exit},${status},${log_file}" >> "$summary"
done

echo "========================================"
echo "Semua proses validasi selesai."
echo "Rekap: $summary"