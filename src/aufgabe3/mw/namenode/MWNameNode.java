package mw.namenode;
import java.net.URI;
import java.util.List;

import javax.ws.rs.Path;
import javax.ws.rs.GET;
import javax.ws.rs.Produces;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import mw.namenode.MWFileMetaData.BlockMetaData;
import mw.namenode.MWFileMetaData.DataNodeAddress;
import javax.ws.rs.POST;
import javax.ws.rs.QueryParam;
import javax.json.bind.annotation.JsonbTransient;
import org.glassfish.jersey.grizzly2.httpserver.GrizzlyHttpServerFactory;
import org.glassfish.jersey.server.ResourceConfig;

import mw.namenode.MWFileMetaData.FileBasicInfo;

import org.glassfish.grizzly.http.server.HttpServer;
import javax.ws.rs.core.MediaType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import javax.ws.rs.PathParam;
import javax.ws.rs.core.Response;
@Path("/namenode")
public class MWNameNode {

    private static final long LEASE_DURATION = 60000; // 60 seconds
    private static final Object lock = new Object();
    private static final Map<String, MWFileMetaData> fileMetaDataMap = new ConcurrentHashMap<>();


    //3.1.4
    private static final List<DataNodeAddress> dataNodes = new ArrayList<>();
    private static final AtomicInteger nextNodeIndex = new AtomicInteger(0);

    @POST
    @Path("/{dateiname}/alloc")
    @Produces(MediaType.APPLICATION_JSON)
    public Response allocateBlock(@PathParam("dateiname") String dateiname) {
        MWFileMetaData metaData = fileMetaDataMap.get(dateiname);
        if (metaData == null) {
            return Response.status(Response.Status.NOT_FOUND)
                    .entity("File not found").type(MediaType.TEXT_PLAIN).build();
        }
        if (dataNodes.isEmpty()) {
            return Response.status(Response.Status.SERVICE_UNAVAILABLE)
                    .entity("No available DataNodes")
                    .type(MediaType.TEXT_PLAIN)
                    .build();
        }
        BlockMetaData newBlock = new BlockMetaData();
        newBlock.blockId = UUID.randomUUID().toString();
        // newBlock.locations.add(dataNodes.get(nextNodeIndex.get()));
        //AtomicInteger 的 get() 和 set() 分别是原子操作，但组合起来并不具有原子性。
        //getAndUpdate() 则会原子地获取旧索引并更新索引，避免多线程竞争
        // nextNodeIndex.set((nextNodeIndex.get() + 1) % dataNodes.size());
        int index = nextNodeIndex.getAndUpdate(i -> (i + 1) % dataNodes.size());
        newBlock.locations.add(dataNodes.get(index));
        //metaData.blocks.add(newBlock); 明确要求 alloc 不修改文件元数据。这一行应该留到 3.1.5 Commit 中实现。
        return Response.ok(newBlock).build();

    }
    public static void main(String[] args) {
        URI uri = URI.create("http://0.0.0.0:60998/");
        ResourceConfig config = new ResourceConfig();
        config.register(MWNameNode.class);

        // ./gradlew runA3NameNode --args="localhost:61001 localhost:61002 localhost:61003"
        for(int i = 0; i < args.length; i++) {
            DataNodeAddress dataNode = new DataNodeAddress();
            String[] parts = args[i].split(":");
            dataNode.host = parts[0];
            dataNode.port = Integer.parseInt(parts[1]);
            dataNodes.add(dataNode);
        }


        HttpServer server = GrizzlyHttpServerFactory.createHttpServer(uri, config);

    }

    @GET
    @Produces(MediaType.APPLICATION_JSON)
    public Response getMetaData() {
        List<FileBasicInfo> metaDataList = fileMetaDataMap.values().stream().map(entry -> entry.fileBasicInfo).toList();
        return Response.ok(metaDataList).build();
    }
    
    @GET
    @Path("/{dateiname}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getFileMetaData( @PathParam("dateiname") String dateiname) {
        MWFileMetaData metaData = fileMetaDataMap.get(dateiname);
        if (metaData != null) {
            return Response.ok(metaData).build();
        } else {
            return Response.status(Response.Status.NOT_FOUND).entity("File not found").type(MediaType.TEXT_PLAIN).build();
        }
    }

    private Response acquireLease( String dateiname) { 
            MWFileMetaData metaData = fileMetaDataMap.get(dateiname);
            if (metaData == null) {
                metaData = new MWFileMetaData();
                metaData.fileBasicInfo = new FileBasicInfo();
                metaData.fileBasicInfo.fileName = dateiname;
                metaData.fileBasicInfo.fileSize = 0;
                fileMetaDataMap.put(dateiname, metaData);
            }

         
                if (metaData.leaseId != null && System.currentTimeMillis() < metaData.leaseExpirationTime) {
                    return Response.status(Response.Status.CONFLICT).entity("File is already locked").type(MediaType.TEXT_PLAIN).build();
                }

                metaData.leaseId = UUID.randomUUID().toString();
                metaData.leaseExpirationTime = System.currentTimeMillis() + LEASE_DURATION;
                
                return Response.ok(metaData.leaseId).build();
            
    }


    public Response renewLease(String dateiname,String leaseId) {
        MWFileMetaData metaData = fileMetaDataMap.get(dateiname);
        if (metaData != null) {
            if (leaseId.equals(metaData.leaseId) && System.currentTimeMillis() < metaData.leaseExpirationTime) {
                long leaseExpirationTime = System.currentTimeMillis() + LEASE_DURATION;
                metaData.leaseExpirationTime = leaseExpirationTime;
                return Response.ok("Lease renewed").build();
            } else {
                return Response.status(Response.Status.FORBIDDEN).entity("Invalid lease ID").type(MediaType.TEXT_PLAIN)
                        .build();
            }
        } else {
            return Response.status(Response.Status.NOT_FOUND).entity("File not found").type(MediaType.TEXT_PLAIN).build();
        }
    }

    @POST
    @Path("/{dateiname}/lock")
    @Produces(MediaType.TEXT_PLAIN)
    public Response lockFile(
            @PathParam("dateiname") String dateiname,
            @QueryParam("leaseId") String leaseId) {
        synchronized (lock) {
            if (leaseId == null) {
                return acquireLease(dateiname);
            } else {
                return renewLease(dateiname, leaseId);
            }
        }
    }

    @POST
    @Path("/{dateiname}/unlock")
    @Produces(MediaType.TEXT_PLAIN)
    public Response releaseLease(@PathParam("dateiname") String dateiname,
            @QueryParam("leaseId") String leaseId){
        synchronized(lock){
            MWFileMetaData metaData = fileMetaDataMap.get(dateiname);
            if (metaData != null) {
                if (leaseId.equals(metaData.leaseId) && System.currentTimeMillis() < metaData.leaseExpirationTime) {
                    metaData.leaseId = null;
                    metaData.leaseExpirationTime = 0;
                    return Response.ok("Lease released").build();
                } else if (leaseId.equals(metaData.leaseId)
                        && System.currentTimeMillis() >= metaData.leaseExpirationTime) {
                    return Response.status(Response.Status.GONE).entity("Lease has expired").type(MediaType.TEXT_PLAIN)
                            .build();
                } else {
                    return Response.status(Response.Status.FORBIDDEN).entity("Invalid lease ID")
                            .type(MediaType.TEXT_PLAIN).build();
                }
            } else {
                return Response.status(Response.Status.NOT_FOUND).entity("File not found").type(MediaType.TEXT_PLAIN)
                        .build();
            }
        }
    }

}
