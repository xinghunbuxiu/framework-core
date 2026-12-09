package io.framework.processor;

import io.framework.api.auth.FrameworkRoleDefinition;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.annotation.processing.SupportedSourceVersion;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import javax.tools.StandardLocation;

/**
 * Compiles role annotations into inert package metadata.
 * Runtime scanning therefore never needs to load application/plugin classes.
 */
@SupportedAnnotationTypes("io.framework.api.auth.FrameworkRoleDefinition")
@SupportedSourceVersion(SourceVersion.RELEASE_17)
public final class FrameworkRoleDefinitionProcessor extends AbstractProcessor {
    private static final Pattern ROLE_CODE = Pattern.compile("[A-Z][A-Z0-9_]{1,63}");
    private static final Pattern ACTION = Pattern.compile("[a-z][a-z0-9]*(\\.[a-z][a-z0-9_-]*)+");

    private final List<RoleDescriptor> roles = new ArrayList<>();
    private final Set<String> roleCodes = new HashSet<>();
    private boolean generated;

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        if (roundEnv.processingOver()) {
            if (!generated && !roles.isEmpty()) generate();
            return true;
        }

        for (Element element : roundEnv.getElementsAnnotatedWith(FrameworkRoleDefinition.class)) {
            if (!(element instanceof TypeElement type)) {
                error(element, "@FrameworkRoleDefinition is only valid on a type");
                continue;
            }
            FrameworkRoleDefinition declaration = type.getAnnotation(FrameworkRoleDefinition.class);
            if (declaration == null) {
                error(type, "Cannot read @FrameworkRoleDefinition metadata");
                continue;
            }
            validateAndCollect(type, declaration);
        }
        return true;
    }

    private void validateAndCollect(TypeElement type, FrameworkRoleDefinition declaration) {
        String code = declaration.code().trim();
        String name = declaration.name().trim();
        if (!ROLE_CODE.matcher(code).matches()) {
            error(type, "Role code must match " + ROLE_CODE.pattern());
            return;
        }
        if (name.isEmpty() || name.length() > 200) {
            error(type, "Role name must contain 1 to 200 characters");
            return;
        }
        if (!roleCodes.add(code)) {
            error(type, "Duplicate Framework role code: " + code);
            return;
        }

        Set<String> actions = new HashSet<>();
        List<String> permissions = new ArrayList<>();
        for (FrameworkRoleDefinition.Permission permission : declaration.permissions()) {
            String action = permission.action().trim();
            if (!ACTION.matcher(action).matches()) {
                error(type, "Invalid Framework action identifier in role " + code + ": " + action);
                return;
            }
            if (!actions.add(action)) {
                error(type, "Duplicate action in role " + code + ": " + action);
                return;
            }
            permissions.add(action);
        }
        permissions.sort(String::compareTo);
        roles.add(new RoleDescriptor(code, name, declaration.description().trim(), List.copyOf(permissions)));
    }

    private void generate() {
        generated = true;
        roles.sort(Comparator.comparing(RoleDescriptor::code));
        try (Writer writer = processingEnv.getFiler()
                .createResource(StandardLocation.CLASS_OUTPUT, "", "META-INF/framework/role-definitions.json")
                .openWriter()) {
            writer.write("{\"schemaVersion\":1,\"roles\":[");
            for (int i = 0; i < roles.size(); i++) {
                if (i > 0) writer.write(",");
                RoleDescriptor role = roles.get(i);
                writer.write("{\"code\":\"" + escape(role.code()) + "\",");
                writer.write("\"name\":\"" + escape(role.name()) + "\",");
                writer.write("\"description\":\"" + escape(role.description()) + "\",");
                writer.write("\"permissions\":[");
                for (int j = 0; j < role.permissions().size(); j++) {
                    if (j > 0) writer.write(",");
                    writer.write("\"" + escape(role.permissions().get(j)) + "\"");
                }
                writer.write("]}");
            }
            writer.write("]}");
        } catch (IOException exception) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR,
                "Cannot generate Framework role metadata: " + exception.getMessage());
        }
    }

    private String escape(String value) {
        StringBuilder escaped = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char current = value.charAt(i);
            switch (current) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (current < 0x20) escaped.append(String.format("\\u%04x", (int) current));
                    else escaped.append(current);
                }
            }
        }
        return escaped.toString();
    }

    private void error(Element element, String message) {
        processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
    }

    private record RoleDescriptor(String code, String name, String description, List<String> permissions) {}
}
