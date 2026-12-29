package com.fishfind.docapi.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fishfind.docapi.domain.DocumentType;
import com.fishfind.docapi.repo.DocumentStore;
import com.fishfind.docapi.repo.FishQueryRepository;
import com.fishfind.docapi.repo.InMemoryDocumentStore;
import com.fishfind.docapi.repo.InMemoryFishQueryRepository;
import com.fishfind.docapi.repo.InMemoryNewsAdminCommandRepository;
import com.fishfind.docapi.repo.InMemoryNewsQueryRepository;
import com.fishfind.docapi.repo.InMemoryNewsWriteRepository;
import com.fishfind.docapi.repo.InMemoryRiverDescriptionCommandRepository;
import com.fishfind.docapi.repo.CatchLogCommandRepository;
import com.fishfind.docapi.repo.InMemoryCatchLogCommandRepository;
import com.fishfind.docapi.repo.FollowRepository;
import com.fishfind.docapi.repo.InMemoryFollowRepository;
import com.fishfind.docapi.repo.InMemoryPushDeviceRepository;
import com.fishfind.docapi.repo.PushDeviceRepository;
import com.fishfind.docapi.repo.AccountSafetyRepository;
import com.fishfind.docapi.repo.InMemoryAccountSafetyRepository;
import com.fishfind.docapi.repo.InMemoryRiverCommentRepository;
import com.fishfind.docapi.repo.RiverCommentRepository;
import com.fishfind.docapi.repo.InMemorySpotRepository;
import com.fishfind.docapi.repo.SpotRepository;
import com.fishfind.docapi.repo.InMemoryRiverFishCommandRepository;
import com.fishfind.docapi.repo.InMemoryRiverLinkCommandRepository;
import com.fishfind.docapi.repo.InMemoryRiverQueryRepository;
import com.fishfind.docapi.repo.ForecastQueryRepository;
import com.fishfind.docapi.repo.InMemoryForecastQueryRepository;
import com.fishfind.docapi.repo.InMemoryMapQueryRepository;
import com.fishfind.docapi.repo.InMemoryIpBlockRepository;
import com.fishfind.docapi.repo.InMemoryHomeRepository;
import com.fishfind.docapi.repo.HomeRepository;
import com.fishfind.docapi.repo.InMemoryWaterListQueryRepository;
import com.fishfind.docapi.repo.IpBlockRepository;
import com.fishfind.docapi.repo.WaterListQueryRepository;
import com.fishfind.docapi.repo.InMemoryNewsNearRepository;
import com.fishfind.docapi.repo.NewsNearRepository;
import com.fishfind.docapi.repo.MapQueryRepository;
import com.fishfind.docapi.repo.InMemoryRegulationCommandRepository;
import com.fishfind.docapi.repo.InMemoryRegulationQueryRepository;
import com.fishfind.docapi.repo.NewsAdminCommandRepository;
import com.fishfind.docapi.repo.NewsQueryRepository;
import com.fishfind.docapi.repo.NewsWriteRepository;
import com.fishfind.docapi.repo.RegulationCommandRepository;
import com.fishfind.docapi.repo.RegulationQueryRepository;
import com.fishfind.docapi.repo.RiverDescriptionCommandRepository;
import com.fishfind.docapi.repo.RiverFishCommandRepository;
import com.fishfind.docapi.repo.RiverLinkCommandRepository;
import com.fishfind.docapi.repo.RiverQueryRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Default backing (active unless the {@code jdbc} profile is set): one in-memory {@link DocumentStore}
 * per entity, so the service runs end-to-end with <strong>no database connection</strong>.
 *
 * <p>The bean names ({@code newsStore}, {@code waterbodyStore}, {@code fishStore},
 * {@code stationStore}) match those produced under the {@code jdbc} profile, so each service injects
 * its store by the same qualifier regardless of which backing is active.
 */
@Configuration
@Profile("!jdbc")
public class InMemoryStoreConfig {

    @Bean
    public DocumentStore newsStore() {
        return new InMemoryDocumentStore(DocumentType.NEWS);
    }

    @Bean
    public DocumentStore waterbodyStore() {
        return new InMemoryDocumentStore(DocumentType.WATERBODY);
    }

    @Bean
    public DocumentStore fishStore() {
        return new InMemoryDocumentStore(DocumentType.FISH);
    }

    @Bean
    public DocumentStore stationStore() {
        return new InMemoryDocumentStore(DocumentType.STATION);
    }

    @Bean
    public NewsQueryRepository newsQueryRepository(ObjectMapper objectMapper) {
        return new InMemoryNewsQueryRepository(objectMapper);
    }

    @Bean
    public NewsAdminCommandRepository newsAdminCommandRepository() {
        return new InMemoryNewsAdminCommandRepository();
    }

    /** News writes land in {@link #newsStore}, so a POST/PUT reads back through GET with no database. */
    @Bean
    public NewsWriteRepository newsWriteRepository(@Qualifier("newsStore") DocumentStore newsStore,
                                                   ObjectMapper objectMapper) {
        return new InMemoryNewsWriteRepository(newsStore, objectMapper);
    }

    @Bean
    public FishQueryRepository fishQueryRepository() {
        return new InMemoryFishQueryRepository();
    }

    @Bean
    public RiverQueryRepository riverQueryRepository(ObjectMapper objectMapper) {
        return new InMemoryRiverQueryRepository(objectMapper);
    }

    @Bean
    public ForecastQueryRepository forecastQueryRepository() {
        return new InMemoryForecastQueryRepository();
    }

    @Bean
    public MapQueryRepository mapQueryRepository(ObjectMapper objectMapper) {
        return new InMemoryMapQueryRepository(objectMapper);
    }

    @Bean
    public WaterListQueryRepository waterListQueryRepository(ObjectMapper objectMapper) {
        return new InMemoryWaterListQueryRepository(objectMapper);
    }

    @Bean
    public IpBlockRepository ipBlockRepository() {
        return new InMemoryIpBlockRepository();
    }

    @Bean
    public HomeRepository homeRepository() {
        return new InMemoryHomeRepository();
    }

    @Bean
    public NewsNearRepository newsNearRepository(ObjectMapper objectMapper) {
        return new InMemoryNewsNearRepository(objectMapper);
    }

    @Bean
    public RiverFishCommandRepository riverFishCommandRepository() {
        return new InMemoryRiverFishCommandRepository();
    }

    @Bean
    public CatchLogCommandRepository catchLogCommandRepository() {
        return new InMemoryCatchLogCommandRepository();
    }

    @Bean
    public SpotRepository spotRepository() {
        return new InMemorySpotRepository();
    }

    @Bean
    public FollowRepository followRepository() {
        return new InMemoryFollowRepository();
    }

    @Bean
    public PushDeviceRepository pushDeviceRepository() {
        return new InMemoryPushDeviceRepository();
    }

    @Bean
    public RiverCommentRepository riverCommentRepository() {
        return new InMemoryRiverCommentRepository();
    }

    @Bean
    public AccountSafetyRepository accountSafetyRepository() {
        return new InMemoryAccountSafetyRepository();
    }

    @Bean
    public RiverDescriptionCommandRepository riverDescriptionCommandRepository() {
        return new InMemoryRiverDescriptionCommandRepository();
    }

    @Bean
    public RiverLinkCommandRepository riverLinkCommandRepository() {
        return new InMemoryRiverLinkCommandRepository();
    }

    @Bean
    public RegulationQueryRepository regulationQueryRepository(ObjectMapper objectMapper) {
        return new InMemoryRegulationQueryRepository(objectMapper);
    }

    @Bean
    public RegulationCommandRepository regulationCommandRepository(ObjectMapper objectMapper) {
        return new InMemoryRegulationCommandRepository(objectMapper);
    }
}
