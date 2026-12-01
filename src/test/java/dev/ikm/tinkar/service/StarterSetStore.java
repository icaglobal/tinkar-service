package dev.ikm.tinkar.service;

import dev.ikm.tinkar.common.id.PublicId;
import dev.ikm.tinkar.common.service.CachingService;
import dev.ikm.tinkar.common.service.PrimitiveData;
import dev.ikm.tinkar.common.service.ServiceKeys;
import dev.ikm.tinkar.common.service.ServiceProperties;
import dev.ikm.tinkar.entity.load.LoadEntitiesFromProtobufFile;
import dev.ikm.tinkar.service.service.impl.TinkarPrimitiveImpl;
import dev.ikm.tinkar.terms.EntityFacade;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * The service, with no part of it replaced, over the reasoned IKE starter set in the memory-only
 * 64-bit store: what a test class starts before its tests and closes after them.
 *
 * <p>The store is the process's one {@link PrimitiveData}, so a test class holds it from its
 * {@code @BeforeAll} to its {@code @AfterAll}, and test classes run one after another.
 */
public final class StarterSetStore implements AutoCloseable {

    /** The starter data, copied by maven-dependency-plugin in process-test-resources. */
    public static final File PB_STARTER_DATA = new File("target/data/ike-starter-set-reasoned-pb.zip");

    private static final String CONTROLLER = "Load Memory-Only 64-bit Store";

    private final File dataRoot;
    private final TinkarPrimitiveImpl primitive;
    private final HeldTinkarService service;

    private StarterSetStore(File dataRoot) {
        this.dataRoot = dataRoot;
        // The store is running, so the primitive layer attaches to it instead of opening one.
        this.primitive = new TinkarPrimitiveImpl(dataRoot.getParent(), dataRoot.getName(), CONTROLLER);
        this.service = new HeldTinkarService(primitive);
    }

    /**
     * Starts the store in a new temporary directory named for the test class, and loads the
     * starter set into it.
     */
    public static StarterSetStore start(Class<?> testClass) throws IOException {
        if (!PB_STARTER_DATA.exists()) {
            throw new IllegalStateException(PB_STARTER_DATA + " is missing: maven-dependency-plugin copies it "
                    + "in process-test-resources");
        }
        File dataRoot = Files.createTempDirectory(testClass.getSimpleName()).toFile();
        CachingService.clearAll();
        ServiceProperties.set(ServiceKeys.DATA_STORE_ROOT, dataRoot);
        PrimitiveData.selectControllerByName(CONTROLLER);
        PrimitiveData.start();
        long count = new LoadEntitiesFromProtobufFile(PB_STARTER_DATA).compute().getTotalCount();
        if (count <= 0) {
            throw new IllegalStateException("No entities loaded from " + PB_STARTER_DATA);
        }
        return new StarterSetStore(dataRoot);
    }

    public TinkarPrimitiveImpl primitive() {
        return primitive;
    }

    /** The service: the real one until a test holds one of its calls. */
    public HeldTinkarService service() {
        return service;
    }

    /** The UUID a request names {@code component} by. */
    public static String uuidOf(EntityFacade component) {
        return uuidOf(component.publicId());
    }

    /** The UUID a request names {@code publicId} by. */
    public static String uuidOf(PublicId publicId) {
        return publicId.asUuidArray()[0].toString();
    }

    /** Stops the store, unless a test has stopped it already, and removes its directory. */
    @Override
    public void close() throws IOException {
        if (PrimitiveData.running()) {
            PrimitiveData.stop();
        }
        try (Stream<Path> paths = Files.walk(dataRoot.toPath())) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
