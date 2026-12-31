package vn.sunvibe.media.store;

import software.amazon.awssdk.awscore.AwsRequestOverrideConfiguration;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

/**
 * The public store on the S3 API of Cloudflare R2, with a credential and a client of its own (ADR-013 decision 2 and
 * amendment, point 6). Every put carries {@code If-None-Match: *}, so a key is written once (a 412 is EXISTS). SDK
 * exceptions become codes and are never logged or attached: their messages hold keys and buckets.
 */
public class S3PublicMediaObjectStore implements PublicMediaObjectStore, AutoCloseable {

    private static final int PRECONDITION_FAILED = 412;

    private final String bucket;
    private final S3Client client;

    private S3PublicMediaObjectStore(String bucket, S3Client client) {
        this.bucket = bucket;
        this.client = client;
    }

    /**
     * A store on {@code settings.mediaBucket()}, the public bucket.
     *
     * @throws IllegalArgumentException when the settings name a quarantine bucket: they are those of a private pair
     */
    public static S3PublicMediaObjectStore create(S3ClientSettings settings) {
        if (settings.quarantineBucket() != null) {
            throw new IllegalArgumentException("The public store has no quarantine bucket.");
        }
        return new S3PublicMediaObjectStore(settings.mediaBucket(), S3ClientsConfig.deadlineClient(settings, MAX_CALL));
    }

    @Override
    public PutOutcome putCreateOnly(String key, byte[] content, Duration atMost) {
        PublicMediaObjectStore.requireWrittenKey(key);
        Consumer<AwsRequestOverrideConfiguration.Builder> deadline = within(atMost);
        try {
            client.putObject(request -> request.bucket(bucket).key(key).ifNoneMatch("*").contentType(CONTENT_TYPE)
                    .cacheControl(CACHE_CONTROL).overrideConfiguration(deadline), RequestBody.fromBytes(content));
            return PutOutcome.CREATED;
        } catch (S3Exception e) {
            if (e.statusCode() == PRECONDITION_FAILED) {
                return PutOutcome.EXISTS;
            }
            throw S3MediaObjectStore.unavailable(e);
        } catch (SdkException e) {
            throw S3MediaObjectStore.unavailable(e);
        }
    }

    @Override
    public void delete(Collection<String> keys, Duration atMost) {
        PublicMediaObjectStore.requireOneDelete(keys);
        if (keys.isEmpty()) {
            return;
        }
        List<ObjectIdentifier> objects = keys.stream().map(key -> ObjectIdentifier.builder().key(key).build()).toList();
        Consumer<AwsRequestOverrideConfiguration.Builder> deadline = within(atMost);
        DeleteObjectsResponse answer;
        try {
            answer = client.deleteObjects(request -> request.bucket(bucket)
                    .delete(delete -> delete.objects(objects).quiet(true)).overrideConfiguration(deadline));
        } catch (SdkException e) {
            throw S3MediaObjectStore.unavailable(e);
        }
        if (!answer.errors().isEmpty()) {
            // The answer is 200 although a key stayed
            throw new StoreUnavailableException(StoreUnavailableException.REFUSED);
        }
    }

    @Override
    public KeyPage list(String startAfterOrNull, int maxKeys, Duration atMost) {
        Consumer<AwsRequestOverrideConfiguration.Builder> deadline = within(atMost);
        try {
            ListObjectsV2Response page = client.listObjectsV2(request -> request.bucket(bucket)
                    .startAfter(startAfterOrNull).maxKeys(maxKeys).overrideConfiguration(deadline));
            return new KeyPage(page.contents().stream().map(S3Object::key).toList(),
                    Boolean.TRUE.equals(page.isTruncated()));
        } catch (SdkException e) {
            throw S3MediaObjectStore.unavailable(e);
        }
    }

    @Override
    public void close() {
        client.close();
    }

    /** The total time of one call: from its start to the last byte of its answer. */
    private static Consumer<AwsRequestOverrideConfiguration.Builder> within(Duration atMost) {
        if (!atMost.isPositive()) {
            throw new StoreUnavailableException(StoreUnavailableException.CONNECTION);
        }
        Duration time = atMost.compareTo(MAX_CALL) < 0 ? atMost : MAX_CALL;
        return override -> override.apiCallTimeout(time);
    }
}
