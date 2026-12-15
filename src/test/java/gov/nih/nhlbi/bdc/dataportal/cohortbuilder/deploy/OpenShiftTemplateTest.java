package gov.nih.nhlbi.bdc.dataportal.cohortbuilder.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * Checks openshift/core/Deployment.yaml against the application, without OpenShift.
 *
 * <p>The pod runs with SPRING_CONFIG_LOCATION pointing at the ConfigMap, which then REPLACES the
 * application.properties inside the image. A setting added only to the image's file therefore never
 * reaches the pod. This test fails when the two drift apart, and when a PG_* variable the search reads
 * is not passed to the container. It reads files from the project root, where Maven runs tests.
 */
class OpenShiftTemplateTest {
    private static final Path TEMPLATE = Path.of("openshift/core/Deployment.yaml");
    private static final Path IMAGE_PROPERTIES = Path.of("src/main/resources/application.properties");
    private static final Path SEARCH_PROPERTIES = Path.of("src/main/resources/postgres-search.properties");

    /** Read by the search with a default, and deliberately not exposed through the template. */
    private static final Set<String> LEFT_AT_DEFAULT = Set.of(
            "PG_PUBLIC_POOL_SIZE", "PG_COUNTING_POOL_SIZE", "PG_MAX_PARTICIPANTS", "PG_MAX_CELLS");

    @Test
    void theConfigMapCarriesEverySettingOfTheImagePropertiesFile() throws IOException {
        Set<String> inImage = propertyKeys(lines(IMAGE_PROPERTIES));
        Set<String> inConfigMap = configMapProperties().keySet();
        assertThat(inConfigMap)
                .as("settings in %s that the pod would never see; add them to the ConfigMap in %s", IMAGE_PROPERTIES, TEMPLATE)
                .containsAll(inImage);
    }

    @Test
    void theConfigMapLoadsThePostgresPropertiesAndDoesNotAutoConfigureADataSource() throws IOException {
        Map<String, String> properties = configMapProperties();
        assertThat(properties.get("spring.config.import")).isEqualTo("classpath:postgres-search.properties");
        // Without this the pod fails at startup: "Failed to configure a DataSource: 'url' attribute is not specified".
        assertThat(properties.get("spring.autoconfigure.exclude"))
                .isEqualTo("org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration");
    }

    @Test
    void everyPgVariableTheSearchReadsIsPassedToTheContainer() throws IOException {
        Set<String> read = new LinkedHashSet<>();
        Matcher m = Pattern.compile("\\$\\{(PG_[A-Z_]+)").matcher(String.join("\n", lines(SEARCH_PROPERTIES)));
        while (m.find()) read.add(m.group(1));
        read.removeAll(LEFT_AT_DEFAULT);
        assertThat(containerEnv().keySet())
                .as("PG_* variables read by %s but not set in the container of %s", SEARCH_PROPERTIES, TEMPLATE)
                .containsAll(read);
    }

    @Test
    void secretsAreInjectedFromASecretNeverAsPlainTemplateValues() throws IOException {
        Map<String, Boolean> env = containerEnv();
        for (var entry : env.entrySet()) {
            String name = entry.getKey();
            boolean secret = name.contains("PASSWORD") || name.contains("CLIENT_SECRET") || name.contains("NOISE_KEY");
            if (secret) assertThat(entry.getValue()).as("%s must come from secretKeyRef", name).isTrue();
        }
    }

    @Test
    void everyTemplateParameterThatIsReferencedIsDefined() throws IOException {
        String template = String.join("\n", lines(TEMPLATE));
        Set<String> defined = new LinkedHashSet<>();
        Matcher definition = Pattern.compile("(?m)^  - name: (\\w+)\\s*$").matcher(template);
        while (definition.find()) defined.add(definition.group(1));
        // OpenShift only substitutes ${NAME}; ${NAME:default} is a Spring placeholder and is left alone.
        Matcher use = Pattern.compile("\\$\\{\\{?(\\w+)}?}").matcher(template);
        List<String> missing = new ArrayList<>();
        while (use.find()) if (!defined.contains(use.group(1))) missing.add(use.group(1));
        assertThat(missing).as("parameters used but not defined in %s", TEMPLATE).isEmpty();
    }

    // ---- parsing -------------------------------------------------------------------------

    private static List<String> lines(Path path) throws IOException {
        return Files.readAllLines(path, StandardCharsets.UTF_8);
    }

    private static Set<String> propertyKeys(List<String> lines) {
        Set<String> keys = new LinkedHashSet<>();
        for (String line : lines) {
            String t = line.strip();
            if (!t.isEmpty() && !t.startsWith("#") && t.contains("=")) keys.add(t.substring(0, t.indexOf('=')).strip());
        }
        return keys;
    }

    /** key=value pairs of the ConfigMap's application.properties block. */
    private static Map<String, String> configMapProperties() throws IOException {
        List<String> all = lines(TEMPLATE);
        int start = -1;
        for (int i = 0; i < all.size(); i++) if (all.get(i).strip().equals("application.properties: |")) start = i;
        assertThat(start).as("application.properties block in %s", TEMPLATE).isGreaterThanOrEqualTo(0);
        int indent = all.get(start + 1).length() - all.get(start + 1).stripLeading().length();
        Map<String, String> properties = new LinkedHashMap<>();
        for (int i = start + 1; i < all.size(); i++) {
            String line = all.get(i);
            if (!line.isBlank() && line.length() - line.stripLeading().length() < indent) break;
            String t = line.strip();
            if (!t.isEmpty() && !t.startsWith("#") && t.contains("=")) {
                properties.put(t.substring(0, t.indexOf('=')).strip(), t.substring(t.indexOf('=') + 1).strip());
            }
        }
        return properties;
    }

    /** PG_* env names of the container, mapped to whether the value comes from a secretKeyRef. */
    private static Map<String, Boolean> containerEnv() throws IOException {
        List<String> all = lines(TEMPLATE);
        Map<String, Boolean> env = new LinkedHashMap<>();
        Pattern name = Pattern.compile("^\\s{16}- name: (PG_\\w+)\\s*$");
        for (int i = 0; i < all.size(); i++) {
            Matcher m = name.matcher(all.get(i));
            if (!m.matches()) continue;
            boolean fromSecret = false;
            for (int j = i + 1; j < all.size() && !all.get(j).matches("^\\s{16}- name: .*"); j++) {
                if (all.get(j).contains("secretKeyRef:")) fromSecret = true;
            }
            env.put(m.group(1), fromSecret);
        }
        return env;
    }
}
