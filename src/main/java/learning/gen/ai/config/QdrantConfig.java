package learning.gen.ai.config;

import io.qdrant.client.QdrantClient;
import io.qdrant.client.QdrantGrpcClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class QdrantConfig {

    @Bean
    public QdrantClient qdrantClient(
            @Value("${spring.ai.vectorstore.qdrant.host:localhost}") String host,
            @Value("${spring.ai.vectorstore.qdrant.port:6333}") int port,
            @Value("${spring.ai.vectorstore.qdrant.use-tls:false}") boolean useTls) {
        return new QdrantClient(
                QdrantGrpcClient.newBuilder(host, port, useTls, false).build()
        );
    }
}
