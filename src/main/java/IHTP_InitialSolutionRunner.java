
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public final class IHTP_InitialSolutionRunner {

    private IHTP_InitialSolutionRunner() {}

    public static void main(String[] args) throws Exception {

        if (args.length != 5) {
            System.err.println(
                "Usage: IHTP_InitialSolutionRunner "
                + "<instance.json> <minutes> "
                + "<solution.json> <log.csv> <seed>"
            );
            System.exit(2);
        }

        String instanceFile = args[0];
        int minutes = Integer.parseInt(args[1]);
        Path solutionFile = Paths.get(args[2]);
        Path logFile = Paths.get(args[3]);
        long seed = Long.parseLong(args[4]);

        if (solutionFile.toAbsolutePath().getParent() != null) {
            Files.createDirectories(
                solutionFile.toAbsolutePath().getParent()
            );
        }

        if (logFile.toAbsolutePath().getParent() != null) {
            Files.createDirectories(
                logFile.toAbsolutePath().getParent()
            );
        }

        // Avoid reusing an old solution if generation fails.
        Files.deleteIfExists(solutionFile);

        boolean feasible = IHTP_Solution.solve(
            instanceFile,
            minutes,
            logFile.toString(),
            solutionFile.toString(),
            seed
        );

        if (!Files.isRegularFile(solutionFile)
                || Files.size(solutionFile) == 0) {
            System.err.println("ERROR: Solution JSON was not exported.");
            System.exit(2);
        }

        System.out.println("=================================");
        System.out.println("INITIAL SOLUTION EXPORTED");
        System.out.println("File: " + solutionFile);
        System.out.println("PA-ILS feasible: " + feasible);
        System.out.println("=================================");

        // An infeasible solution is still exported for analysis.
        // The Bash script will validate its hard violations.
    }
}
