package learning.gen.ai.model;

public record Movie(
        String title,
        String genre,
        String country,
        String language,
        int year,
        double rating,
        String description
) {
}
