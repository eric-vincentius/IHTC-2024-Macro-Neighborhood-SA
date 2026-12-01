# Integrated Healthcare Timetabling Competition (IHTC) 2024 Solution Using Adaptive Macro-Neighborhood-Based Simulated Annealing 

This repository contains the implementation of an optimization algorithm for the **Integrated Healthcare Timetabling Competition (IHTC)** problem. The project is developed as part of an undergraduate thesis and focuses on generating optimized hospital treatment schedules while avoiding hard constraint violations and minimize soft constraint costs.

The repository includes:

- A Java-based optimization program.
- PA-ILS for initial solution generation.
- Simulated Annealing (SA) for solution optimization.
- Automated experiment execution scripts.
- A C++-based IHTP solution validator.
- Automated validation scripts for evaluating benchmark instances.

---

## 1. Prerequisites

Before running the project, make sure the following software is installed:

| Software | Purpose |
|---|---|
| Java JDK 17 | Required to compile and run the Java application |
| Apache Maven | Project dependency management and build automation |
| Bash | Required to execute the automation scripts |
| GCC/G++ Compiler | Required to compile the C++ validator if rebuilding it |
| MSYS2 UCRT64 | Recommended Windows environment for C++ compilation and Bash utilities |
| Git (optional) | Repository cloning and version control |

### 1.1. Install Java JDK 17

Maven requires a Java Development Kit (JDK) to compile and run the project.

1. Download JDK 17 from [Eclipse Temurin](https://adoptium.net/temurin/releases/?version=17).
2. Select the appropriate operating system and architecture.
3. Install the downloaded JDK.
4. Configure the `JAVA_HOME` environment variable to point to the JDK installation directory.
5. Add the JDK `bin` directory to your system `PATH`.

For Windows, environment variables can be configured through:

`Settings → System → About → Advanced system settings → Environment Variables`

Example:

```text
JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-17
```

Add the following to the system `Path`:

```text
%JAVA_HOME%\bin
```

Verify the installation:

```bash
java -version
javac -version
```

Both commands should report Java version 17.

### 1.2. Install and Configure Apache Maven

Apache Maven is used to manage project dependencies, compile the Java source code, and execute the optimization program.

**Step 1. Download Maven**

1. Visit the official [Apache Maven download page](https://maven.apache.org/download.cgi).
2. Download the latest stable Binary ZIP archive for Windows or Binary TAR.GZ archive for Linux/macOS.
3. Extract the downloaded archive into a permanent directory.

For example, on Windows:

```text
C:\Program Files\Apache\maven
```

The extracted directory should contain folders such as `bin`, `boot`, and `conf`.

**Step 2. Configure Maven Environment Variables (Windows)**

Open Windows Environment Variables and create a new system environment variable:

```text
Variable name: MAVEN_HOME
Variable value: C:\Program Files\Apache\maven
```

Add the following entry to the system `Path` variable:

```text
%MAVEN_HOME%\bin
```

Make sure to use the actual directory where Maven was extracted.

**Step 3. Activate Maven**

Close and reopen your terminal (Command Prompt, PowerShell, or Git Bash) to load the updated environment variables.

Verify the installation:

```bash
mvn -version
```

The output should display the installed Maven version and the Java version used by Maven.

**Step 4. Verify the Project Build**

Navigate to the repository root directory:

```bash
cd path/to/ihtp-optimizer
```

Run:

```bash
mvn clean compile
```

If the compilation completes successfully, Maven is correctly configured.

---

## 2. Running the Optimization Experiments

The repository provides an automation script named `run_all.sh` to execute the complete optimization pipeline across the selected IHTP benchmark instances.

The optimization pipeline consists of two phases:

1. **PA-ILS:** Generates an initial solution.
2. **Simulated Annealing (SA):** Optimizes the initial solution to obtain a better final solution.

Each instance has a total pipeline time limit of 600 seconds by default.

### 2.1. Running on Bash (Linux/macOS/MSYS2/Git Bash)

Open a Bash terminal and navigate to the repository root directory.

If necessary, grant execution permission:

```bash
chmod +x run_all.sh
```

Execute the script:

```bash
./run_all.sh
```

The script automatically:

1. Checks whether GNU `timeout` and Maven are installed.
2. Compiles the Java project using `mvn clean compile`.
3. Processes the selected benchmark instances.
4. Generates initial solutions using PA-ILS.
5. Allocates the remaining execution time to SA.
6. Saves the final solutions and optimization logs.
7. Displays an experiment summary after all instances have been processed.

**Important:** Execute the script from the repository root directory because its dataset and output paths are relative to that directory.

### 2.2. Running on Windows PowerShell

On Windows, the Bash script can be executed through Git Bash or MSYS2.

Make sure Git for Windows or MSYS2 is installed and that Bash is available.

Navigate to the repository directory:

```powershell
cd path\to\ihtp-optimizer
```

If Git Bash is installed in its default location, execute:

```powershell
& "C:\Program Files\Git\bin\bash.exe" ./run_all.sh
```

Alternatively, if Bash is already available in your PowerShell `PATH`:

```powershell
bash ./run_all.sh
```

**Note:** `run_all.sh` requires Bash utilities such as `timeout` and `seq`. If these commands are unavailable, use Git Bash or MSYS2 with the required utilities installed.

### 2.3. Configuring the Optimization Parameters

Before executing `run_all.sh`, you can modify the configuration variables at the beginning of the script.

The following parameters control the experiment:

| Variable | Description |
|---|---|
| `PIPELINE_LIMIT_SECONDS` | Maximum total execution time allocated to each instance. Default: 600 seconds. |
| `PA_MAX_SECONDS` | Maximum external execution time for PA-ILS, in seconds. |
| `PA_MINUTES` | Execution duration passed to the PA-ILS Java runner, in minutes. |
| `PAILS_SEED` | Random seed used by PA-ILS. |
| `SA_SEED` | Random seed used by Simulated Annealing. |
| `SA_SAFETY_MARGIN` | Time reserved for SA shutdown and output finalization, in seconds. |
| `RUN` | Experiment run identifier used to organize output directories. |
| `START_INSTANCE` | First benchmark instance to process. |
| `END_INSTANCE` | Last benchmark instance to process. |

**Example configuration:**

```bash
PIPELINE_LIMIT_SECONDS=600

# PA-ILS configuration
PA_MAX_SECONDS=120
PA_MINUTES=2
PAILS_SEED=1

# SA configuration
SA_SEED=1

# Reserve time for shutdown and output finalization
SA_SAFETY_MARGIN=5

RUN="run1"

START_INSTANCE=1
END_INSTANCE=30
```

#### Changing the experiment run number

To execute another experimental run, modify:

```bash
RUN="run2"
```

The script automatically creates the corresponding output directories:

```text
initial_solutions/run2/
initial_logs/run2/
final_solutions/run2/
logs/run2/
```

This allows different experiment runs to be stored separately.

#### Changing random seeds

To use different random seeds for PA-ILS and SA, modify:

```bash
PAILS_SEED=123
SA_SEED=42
```

The two algorithms have independent seed configurations.

#### Selecting specific benchmark instances

To process instances `i08` through `i17`, modify:

```bash
START_INSTANCE=8
END_INSTANCE=17
```

To process only instance `i26`:

```bash
START_INSTANCE=26
END_INSTANCE=26
```

The script automatically formats the instance numbers into the corresponding dataset filenames, such as `i01.json`, `i02.json`, and `i30.json`.

#### Increasing the PA-ILS execution time

If PA-ILS requires more time to generate an initial solution, increase both time parameters.

For example:

```bash
PA_MAX_SECONDS=300
PA_MINUTES=5
```

- `PA_MAX_SECONDS` controls the external timeout imposed by GNU `timeout`.
- `PA_MINUTES` is passed to `IHTP_InitialSolutionRunner` as its execution-time argument.

Make sure the values are consistent. `PA_MAX_SECONDS` should generally be slightly greater than or equal to the duration requested through `PA_MINUTES`.

**Understanding the PA-ILS → SA time allocation**

The script uses the remaining pipeline time to determine the SA execution budget.

The calculation is:

```text
Remaining Time = PIPELINE_LIMIT_SECONDS - Elapsed Time

SA Time Budget = Remaining Time - SA_SAFETY_MARGIN
```

For example, with a 600-second pipeline limit, if PA-ILS takes 120 seconds and the safety margin is 5 seconds:

```text
Pipeline Limit : 600 seconds
PA-ILS Runtime : 120 seconds
Safety Margin  : 5 seconds
SA Budget      : 475 seconds
```

This means that SA receives the remaining execution time rather than a fixed duration.

### 2.4. Optimization Output Structure

The optimization script automatically generates the following directory structure:

```text
initial_solutions/
└── run1/
    ├── i01.json
    ├── i02.json
    └── ...

initial_logs/
└── run1/
    ├── i01.csv
    ├── i02.csv
    └── ...

final_solutions/
└── run1/
    ├── i01.json
    ├── i02.json
    └── ...

logs/
└── run1/
    ├── i01_log.csv
    ├── i01_result_summary.json
    ├── i02_log.csv
    ├── i02_result_summary.json
    └── ...
```

| Directory | Contents |
|---|---|
| `initial_solutions/` | Initial solutions generated by PA-ILS. |
| `initial_logs/` | PA-ILS execution logs. |
| `final_solutions/` | Final optimized solutions generated by SA. |
| `logs/` | SA iteration logs and result summaries. |

**Important:** The script removes previous output files for the same instance before starting a new optimization. Therefore, use different `RUN` values to preserve results from previous experimental runs.

---

## 3. Installing and Configuring a C++ Compiler

The IHTP validator is a C++ executable. The repository includes the validator executable at:

```text
validator/IHTP_Validator.exe
```

A C++ compiler is required if you need to compile or rebuild the validator from its source code.

On Windows, **MSYS2 with the UCRT64 environment** is recommended.

### 3.1. Install MSYS2

1. Visit the official [MSYS2 website](https://www.msys2.org/).
2. Download the MSYS2 installer.
3. Run the installer and follow the installation instructions.
4. Install MSYS2 into the default directory:

```text
C:\msys64
```

5. After installation, open the **MSYS2 UCRT64** terminal from the Windows Start Menu.

### 3.2. Install the GCC C++ Compiler

Inside the MSYS2 UCRT64 terminal, update the package database:

```bash
pacman -Syu
```

If the terminal asks you to close and restart, do so. Reopen the MSYS2 UCRT64 terminal and continue with:

```bash
pacman -Su
```

Install the UCRT64 GCC toolchain:

```bash
pacman -S --needed mingw-w64-ucrt-x86_64-gcc
```

This package provides the GCC compiler, including G++ for C++ development.

### 3.3. Verify the Compiler Installation

Execute:

```bash
g++ --version
```

If the installation is successful, the terminal should display the installed G++ version.

You can also verify the compiler location:

```bash
which g++
```

The expected location should be similar to:

```text
/ucrt64/bin/g++
```

**Important:** Use the MSYS2 UCRT64 terminal when compiling the validator to ensure that the correct compiler and environment are available.

The existing `IHTP_Validator.exe` can be executed directly without recompiling it, provided that the executable is present and compatible with the Windows environment.

---

## 4. Validating Optimization Results

After completing the optimization experiments, execute `validate_all.sh` to evaluate the generated solutions using the IHTP validator.

The validator calculates the hard constraint cost and soft constraint cost for each benchmark instance.

### 4.1. Running the Validation Script

Open the MSYS2 UCRT64 terminal and navigate to the repository root directory.

Grant execution permission if necessary:

```bash
chmod +x validate_all.sh
```

Execute:

```bash
./validate_all.sh
```

The script automatically:

1. Creates the validation log directory.
2. Initializes the validation summary CSV file.
3. Iterates through the selected benchmark instances.
4. Checks whether the dataset and solution files exist.
5. Executes `IHTP_Validator.exe` for each valid instance.
6. Saves detailed validator output into individual text log files.
7. Records the validation status and exit code in the summary CSV.

**Note:** The validator script does not compile the C++ executable automatically. Make sure `validator/IHTP_Validator.exe` is already available before running validation.

### 4.2. Configuring the Validation Script

Before executing `validate_all.sh`, you can modify the following variables inside the script.

**1. Solution file**

Locate the following line:

```bash
solution_file="./final_solutions/run1/${instance}.json"
```

This variable specifies the location of the optimized solution to be validated.

For example, if you want to validate solutions from Run 2, change it to:

```bash
solution_file="./final_solutions/run2/${instance}.json"
```

Make sure the selected directory contains the corresponding solution files.

**2. Validation log file**

Locate:

```bash
log_file="./validator_logs/run1/${instance}_validator.txt"
```

This variable determines where the detailed validation output for each instance will be saved.

For example:

```bash
log_file="./validator_logs/run2/${instance}_validator.txt"
```

You can change the directory and filename to organize validation logs from different experimental runs.

Make sure the parent directory exists before executing the script. For example, add the following command near the beginning of `validate_all.sh`:

```bash
mkdir -p "./validator_logs/run2"
```

**3. Selecting the benchmark instance range**

Locate the following loop:

```bash
for number in $(seq -w 1 30); do
```

The values `1` and `30` represent the first and last benchmark instances to validate.

To validate instances `i08` through `i17`, change the loop to:

```bash
for number in $(seq -w 8 17); do
```

To validate only instance `i26`:

```bash
for number in $(seq -w 26 26); do
```

The `-w` option ensures that instance numbers are zero-padded, producing identifiers such as `01`, `02`, ..., `30`.

### 4.3. Validation Output Structure

The validation process generates the following outputs:

```text
batch_output/
└── validator_summary.csv

validator_logs/
└── run1/
    ├── i01_validator.txt
    ├── i02_validator.txt
    └── ...

```

The summary file contains the following columns:

| Column | Description |
|---|---|
| `instance` | Benchmark instance identifier. |
| `instance_file` | Path to the original benchmark dataset. |
| `solution_file` | Path to the optimized solution being validated. |
| `exit_code` | Exit code returned by the validator. |
| `status` | Validation status, such as `SUCCESS`, `VALIDATOR_ERROR`, `INSTANCE_NOT_FOUND`, or `SOLUTION_NOT_FOUND`. |
| `log_file` | Path to the detailed validation output. |

The detailed text logs contain the validator output generated with the `verbose` argument.

### 4.4. Understanding the Validation Metrics

The validator evaluates two main objective components:

| Metric | Description |
|---|---|
| Hard Cost | Measures violations of hard constraints. A value of zero indicates that all hard constraints are satisfied. |
| Soft Cost | Measures violations of soft constraints based on their corresponding penalty weights. Lower values indicate better solutions. |

The validation results can be used to compare optimization performance across different instances, random seeds, and experimental runs.

---

## 5. Recommended Experiment Workflow

The following workflow is recommended when conducting optimization experiments:

**Step 1. Configure the optimization experiment**

Modify the configuration variables in `run_all.sh`, including:

- `RUN`
- `PAILS_SEED`
- `SA_SEED`
- `START_INSTANCE`
- `END_INSTANCE`
- `PA_MAX_SECONDS`
- `PA_MINUTES`

**Step 2. Run the optimization pipeline**

Execute:

```bash
./run_all.sh
```

The script generates initial solutions using PA-ILS and optimizes them using SA.

**Step 3. Configure validation**

Modify the following settings in `validate_all.sh`:

- `solution_file`: Select the optimization run to validate.
- `log_file`: Specify where detailed validation logs should be stored.
- Instance range: Modify the `seq` arguments to select the benchmark instances.

**Step 4. Run the validator**

Execute:

```bash
./validate_all.sh
```

**Step 5. Analyze the results**

Review `batch_output/validator_summary.csv` and the individual validator logs to compare hard and soft costs across the benchmark instances.

---

## 6. Troubleshooting

| Problem | Possible Solution |
|---|---|
| `mvn: command not found` | Check the Maven installation and verify that Maven's `bin` directory is included in the system `PATH`. |
| `java: command not found` | Verify the JDK installation and configure `JAVA_HOME` and `PATH`. |
| `g++: command not found` | Open the MSYS2 UCRT64 terminal and verify that the UCRT64 GCC package is installed. |
| `timeout: command not found` | Install or use an environment that provides GNU Coreutils, such as MSYS2 or Git Bash with the required utilities. |
| `Permission denied` when executing a script | Run `chmod +x run_all.sh` or `chmod +x validate_all.sh`. |
| Bash script does not execute in PowerShell | Execute the script through Git Bash or MSYS2 Bash instead of invoking it as a native PowerShell script. |
| Dataset file not found | Verify that the corresponding JSON file exists in the `dataset/` directory. |
| Initial solution file not generated | Check the PA-ILS configuration, execution logs, and timeout settings. |
| Final solution file not generated | Check the SA execution logs, remaining time budget, and initial solution availability. |
| Validator executable not found | Verify that `validator/IHTP_Validator.exe` exists in the repository. |
| Validation log cannot be saved | Make sure the parent directory specified by `log_file` exists. |
| Solution file not found during validation | Check whether `solution_file` points to the correct optimization run and output directory. |

---

## 7. Notes

- Always execute the scripts from the repository root directory.
- Use different `RUN` values to keep experimental outputs organized.
- Record the random seeds used in each experiment to support reproducibility.
- Ensure that Java, Maven, Bash, and the C++ compiler environment are correctly configured.
- Verify the generated optimization solutions before running validation.
- The validation summary CSV is overwritten whenever `validate_all.sh` is executed. Rename or back up previous summaries if you want to preserve results from earlier validation runs.

