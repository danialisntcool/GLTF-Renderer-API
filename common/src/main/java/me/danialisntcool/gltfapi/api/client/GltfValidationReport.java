package me.danialisntcool.gltfapi.api.client;

import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Locale;

public record GltfValidationReport(ResourceLocation model, boolean loads, List<Issue> issues, int omitted) {
    public enum Severity { ERROR, WARNING, INFO }

    // The path is a JSON pointer into the glTF document. It is empty for the whole file.
    public record Issue(Severity severity, String path, String message, String fix) {
    }

    public GltfValidationReport {
        issues = List.copyOf(issues);
    }

    public int count(Severity severity) {
        return (int) issues.stream().filter(issue -> issue.severity() == severity).count();
    }

    public String text() {
        StringBuilder text = new StringBuilder(model.toString()).append(loads ? "\nLoads" : "\nDoes not load").append(": ")
                .append(count(Severity.ERROR)).append(" errors, ").append(count(Severity.WARNING)).append(" warnings, ")
                .append(count(Severity.INFO)).append(" notes\n");
        for (Issue issue : issues) {
            text.append("\n[").append(issue.severity().name().toLowerCase(Locale.ROOT)).append("] ")
                    .append(issue.path().isEmpty() ? "(file)" : issue.path()).append("\n  ").append(issue.message()).append('\n');
            if (!issue.fix().isEmpty()) text.append("  Fix: ").append(issue.fix()).append('\n');
        }
        if (omitted > 0) text.append("\n").append(omitted).append(" more issues were left out.\n");
        return text.toString();
    }
}