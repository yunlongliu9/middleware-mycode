package mw.namenode;
import java.net.URI;
import java.util.List;

import javax.ws.rs.Path;
import javax.ws.rs.Consumes;
import javax.ws.rs.DELETE;
import javax.ws.rs.DefaultValue;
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
    public Response  allocateBlock(@PathParam("dateiname") String dateiname) {
        synchronized(lock){
            MWFileMetaData metaData = fileMetaDataMap.get(dateiname);
            if (metaData == null) {
                return Response.status(Response.Status.NOT_FOUND)
                        .entity("File not found").type(MediaType.TEXT_PLAIN).build();
            }
            if (dataNodes.isEmpty() ) {
                return Response.status(Response.Status.SERVICE_UNAVAILABLE)
                        .entity("No available DataNodes")
                        .type(MediaType.TEXT_PLAIN)
                        .build();
            }
            if (metaData.fileBasicInfo.replicas > dataNodes.size()) {
                return Response.status(Response.Status.BAD_REQUEST)
                        .entity("Requested replicas exceed available DataNodes")
                        .type(MediaType.TEXT_PLAIN)
                        .build();
            }
            int replicas = metaData.fileBasicInfo.replicas;
            BlockMetaData newBlock = new BlockMetaData();
            newBlock.blockId = UUID.randomUUID().toString(); //同一个block,多个位置而已;
            for(int j = 0; j < replicas; j++) {
                int index = nextNodeIndex.getAndUpdate(i -> (i + 1) % dataNodes.size());
                newBlock.locations.add(dataNodes.get(index));
            }
            
            return Response.ok(newBlock).build();
        }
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

    private Response acquireLease( String dateiname, int replicas) { 
        
            MWFileMetaData metaData = fileMetaDataMap.get(dateiname);
            if (metaData == null) {
                if (replicas < 1 || replicas > dataNodes.size()) {
                    return Response.status(Response.Status.BAD_REQUEST)
                            .entity("Invalid replication factor").build();
                }
               
                metaData = new MWFileMetaData();
                metaData.fileBasicInfo = new FileBasicInfo();
                metaData.fileBasicInfo.replicas = replicas;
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


    @Path ("/{dateiname}/commit")
    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.TEXT_PLAIN)
    public Response commitMetadata(
        @PathParam("dateiname") String dateiname,
            @QueryParam("leaseId") String leaseId,
            @QueryParam("size") long size,
            BlockMetaData block){
            synchronized(lock){
                MWFileMetaData metaData = fileMetaDataMap.get(dateiname);
                if (metaData == null) {
                    return Response.status(Response.Status.NOT_FOUND).entity("File not found").type(MediaType.TEXT_PLAIN).build();
                }
                if (leaseId == null||!leaseId.equals(metaData.leaseId) || System.currentTimeMillis() >= metaData.leaseExpirationTime) {
                    return Response.status(Response.Status.FORBIDDEN).entity("Invalid or expired lease ID").type(MediaType.TEXT_PLAIN).build();
                }

                if (block == null
                        || block.blockId == null
                        || block.blockId.isBlank()
                        || block.locations == null
                        || block.locations.isEmpty()
                        || size <= 0
                        || size > 1024 * 1024) {

                    return Response.status(Response.Status.BAD_REQUEST)
                            .entity("Invalid block or size")
                            .build();
                }
                metaData.blocks.add(block);
                metaData.fileBasicInfo.fileSize += size;
                return Response.ok("Metadata committed").build();
            }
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
            @QueryParam("leaseId") String leaseId,
        @DefaultValue("1")
@QueryParam("replicas") int replicas) {
    
        synchronized (lock) {
            if (leaseId == null) {
                return acquireLease(dateiname,replicas);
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

    @Path("/{dateiname}")
    @DELETE
    @Produces(MediaType.TEXT_PLAIN)
    public Response deleteFile(@PathParam("dateiname") String dateiname) {
        synchronized(lock){
            MWFileMetaData metaData = fileMetaDataMap.get(dateiname);
            if (metaData == null){
                return Response.status(Response.Status.NOT_FOUND).entity("File not found").type(MediaType.TEXT_PLAIN)
                        .build();
            }

            if (metaData.leaseId == null || System.currentTimeMillis() >= metaData.leaseExpirationTime) {
                fileMetaDataMap.remove(dateiname);
                return Response.ok("File deleted").build();
            }else{
                return Response.status(Response.Status.CONFLICT).entity("because of Lease , can not delete").type(MediaType.TEXT_PLAIN)
                        .build();
            }
        }
    }

}
