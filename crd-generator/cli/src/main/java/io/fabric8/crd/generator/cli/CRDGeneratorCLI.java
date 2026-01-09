package io.fabric8.crd.generator.cli;

import io.fabric8.crd.generator.collector.CustomResourceCollector;
import io.fabric8.crdv2.generator.CRDGenerationInfo;
import io.fabric8.crdv2.generator.CRDGenerator;
import io.fabric8.kubernetes.api.model.HasMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import picocli.CommandLine;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.util.*;

/**
 * CRD-Generator Command Line Interface.
 */
@CommandLine.Command(
    name = "crd-gen",
    description = "Generate Kubernetes Custom Resource Definitions (CRDs) from Java classes",
    mixinStandardHelpOptions = true,
    versionProvider = KubernetesClientVersionProvider.class
)
public class CRDGeneratorCLI implements Runnable {

  private static final Logger log = LoggerFactory.getLogger(CRDGeneratorCLI.class);

  private CRDGenerationInfo crdGenerationInfo = new CRDGenerationInfo();

  private final Set<String> customResourceClassNames = new HashSet<>();
  private final Set<File> filesToScan = new HashSet<>();

  @CommandLine.Spec
  CommandLine.Model.CommandSpec spec;

  // ------------------- OPTIONS -------------------

  @CommandLine.Option(
      names = {"-o", "--output-dir"},
      description = "Directory where CRDs will be generated",
      showDefaultValue = CommandLine.Help.Visibility.ALWAYS
  )
  private File outputDirectory = new File(".");

  @CommandLine.Option(
      names = {"-cp", "--classpath"},
      paramLabel = "<classpathElement>",
      description = "Additional classpath element"
  )
  private List<String> classpathElements = new ArrayList<>();

  @CommandLine.Option(names = "--force-index", defaultValue = "false")
  private boolean forceIndex;

  @CommandLine.Option(names = "--force-scan", defaultValue = "false")
  private boolean forceScan;

  @CommandLine.Option(names = "--no-parallel", defaultValue = "false")
  private boolean parallelDisabled;

  @CommandLine.Option(names = "--implicit-preserve-unknown-fields", defaultValue = "false")
  private boolean implicitPreserveUnknownFields;

  @CommandLine.Option(names = "--min-quotes", defaultValue = "false")
  private boolean minQuotes;

  @CommandLine.Option(names = "--include-package", paramLabel = "<package>")
  private List<String> includedPackages = new ArrayList<>();

  @CommandLine.Option(names = "--exclude-package", paramLabel = "<package>")
  private List<String> excludedPackages = new ArrayList<>();

  @CommandLine.Option(
      names = "-v",
      description = "Verbose output (can be repeated)"
  )
  private List<Boolean> verbose = new ArrayList<>();

  // ------------------- PARAMETERS -------------------

  @CommandLine.Parameters(
      paramLabel = "<source>",
      arity = "1..*",
      converter = SourceParameterTypeConverter.class,
      description = "Directory, JAR file, or fully qualified Custom Resource class name"
  )
  void setParameters(List<SourceParameter> parameters) {
    customResourceClassNames.clear();
    filesToScan.clear();

    parameters.forEach(p -> {
      if (p instanceof SourceParameter.CustomResourceClass) {
        customResourceClassNames.add(
            ((SourceParameter.CustomResourceClass) p).getValue()
        );
      } else if (p instanceof SourceParameter.FileToScan) {
        filesToScan.add(
            ((SourceParameter.FileToScan) p).getValue()
        );
      }
    });
  }

  // ------------------- CORE LOGIC -------------------

  @Override
  public void run() {
    LoggingConfiguration.configureLogger(verbose);

    List<String> classpath = getClasspathElements();

    log.debug("CR classes: {}", customResourceClassNames);
    log.debug("Scan files: {}", filesToScan);
    log.debug("Classpath: {}", classpath);

    CustomResourceCollector collector = new CustomResourceCollector()
        .withClasspathElements(classpath)
        .withFilesToScan(filesToScan)
        .withForceIndex(forceIndex)
        .withForceScan(forceScan)
        .withCustomResourceClasses(customResourceClassNames)
        .withIncludePackages(includedPackages)
        .withExcludePackages(excludedPackages);

    List<Class<? extends HasMetadata>> crClasses =
        collector.findCustomResourceClasses();

    if (crClasses.isEmpty()) {
      throw new CustomResourceClassNotFoundException();
    }

    File outDir = getValidatedOutputDirectory();

    CRDGenerator generator = new CRDGenerator()
        .customResourceClasses(crClasses)
        .withParallelGenerationEnabled(!parallelDisabled)
        .withImplicitPreserveUnknownFields(implicitPreserveUnknownFields)
        .withMinQuotes(minQuotes)
        .inOutputDir(outDir);

    crdGenerationInfo = generator.detailedGenerate();

    crdGenerationInfo.getCRDDetailsPerNameAndVersion()
        .forEach((name, versions) -> {
          getOut().printf("Generated CRD %s:%n", name);
          versions.forEach((v, info) ->
              getOut().printf(" %s -> %s%n", v, info.getFilePath()));
        });
  }

  // ------------------- HELPERS -------------------

  private File getValidatedOutputDirectory() {
    try {
      File dir = outputDirectory.getCanonicalFile();
      Files.createDirectories(dir.toPath());

      if (!dir.canWrite()) {
        throw new CRDGeneratorCliException(
            "Output directory is not writable: " + dir);
      }
      return dir;
    } catch (IOException e) {
      throw new CRDGeneratorCliException(
          "Invalid output directory: " + outputDirectory, e);
    }
  }

  private List<String> getClasspathElements() {
    Set<String> cp = new LinkedHashSet<>(classpathElements);
    filesToScan.forEach(f -> cp.add(f.getPath()));
    return new ArrayList<>(cp);
  }

  private PrintWriter getOut() {
    return spec.commandLine().getOut();
  }

  CRDGenerationInfo getCrdGenerationInfo() {
    return crdGenerationInfo;
  }

  // ------------------- ENTRY POINT -------------------

  public static void main(String[] args) {
    System.exit(exec(args));
  }

  public static int exec(String[] args) {
    return new CommandLine(new CRDGeneratorCLI())
        .setExecutionExceptionHandler(
            new CRDGeneratorExecutionExceptionHandler(() -> "")
        )
        .execute(args);
  }
}
