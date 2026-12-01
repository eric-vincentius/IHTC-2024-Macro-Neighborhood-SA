#!/bin/bash

# Extract IHTP soft constraint costs i01-i30 into one CSV file

OUTPUT_DIR="./validator_logs/run1"
CSV_FILE="./soft_constraint_summary.csv"

# CSV Header
echo "instance,RoomAgeMix,RoomSkillLevel,ContinuityOfCare,ExcessiveNurseWorkload,OpenOperatingTheater,SurgeonTransfer,PatientDelay,ElectiveUnscheduledPatients,total_cost" > "$CSV_FILE"

for i in $(seq -w 1 30); do

    INSTANCE="i${i}"
    FILE="${OUTPUT_DIR}/${INSTANCE}_validator.txt"

    if [ ! -f "$FILE" ]; then
        echo "WARNING: File not found: $FILE"
        echo "$INSTANCE,NA,NA,NA,NA,NA,NA,NA,NA,NA" >> "$CSV_FILE"
        continue
    fi

    echo "Processing $INSTANCE ..."

    # Extract weighted costs
    #
    # Example:
    # RoomAgeMix............................15 (  5 X   3)
    #
    # Result:
    # 15

    ROOM_AGE=$(grep "^RoomAgeMix" "$FILE" | \
        sed -E 's/^[A-Za-z]+[.]+([0-9]+).*/\1/')

    ROOM_SKILL=$(grep "^RoomSkillLevel" "$FILE" | \
        sed -E 's/^[A-Za-z]+[.]+([0-9]+).*/\1/')

    CONTINUITY=$(grep "^ContinuityOfCare" "$FILE" | \
        sed -E 's/^[A-Za-z]+[.]+([0-9]+).*/\1/')

    EXCESSIVE_WORKLOAD=$(grep "^ExcessiveNurseWorkload" "$FILE" | \
        sed -E 's/^[A-Za-z]+[.]+([0-9]+).*/\1/')

    OPEN_OT=$(grep "^OpenOperatingTheater" "$FILE" | \
        sed -E 's/^[A-Za-z]+[.]+([0-9]+).*/\1/')

    SURGEON_TRANSFER=$(grep "^SurgeonTransfer" "$FILE" | \
        sed -E 's/^[A-Za-z]+[.]+([0-9]+).*/\1/')

    PATIENT_DELAY=$(grep "^PatientDelay" "$FILE" | \
        sed -E 's/^[A-Za-z]+[.]+([0-9]+).*/\1/')

    ELECTIVE_UNSCHEDULED=$(grep "^ElectiveUnscheduledPatients" "$FILE" | \
        sed -E 's/^[A-Za-z]+[.]+([0-9]+).*/\1/')

    # Example:
    # Total cost = 4941
    TOTAL_COST=$(grep "^Total cost" "$FILE" | \
        sed -E 's/.*=[[:space:]]*([0-9]+).*/\1/')

    # If value is missing, put NA
    ROOM_AGE=${ROOM_AGE:-NA}
    ROOM_SKILL=${ROOM_SKILL:-NA}
    CONTINUITY=${CONTINUITY:-NA}
    EXCESSIVE_WORKLOAD=${EXCESSIVE_WORKLOAD:-NA}
    OPEN_OT=${OPEN_OT:-NA}
    SURGEON_TRANSFER=${SURGEON_TRANSFER:-NA}
    PATIENT_DELAY=${PATIENT_DELAY:-NA}
    ELECTIVE_UNSCHEDULED=${ELECTIVE_UNSCHEDULED:-NA}
    TOTAL_COST=${TOTAL_COST:-NA}

    # Write one row
    echo "$INSTANCE,$ROOM_AGE,$ROOM_SKILL,$CONTINUITY,$EXCESSIVE_WORKLOAD,$OPEN_OT,$SURGEON_TRANSFER,$PATIENT_DELAY,$ELECTIVE_UNSCHEDULED,$TOTAL_COST" \
        >> "$CSV_FILE"

done

echo ""
echo "=========================================="
echo "Extraction finished."
echo "CSV saved to:"
echo "$CSV_FILE"
echo "=========================================="