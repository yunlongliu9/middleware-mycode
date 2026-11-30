package mw.dfsclient;

import java.util.concurrent.atomic.AtomicReference;
import java.io.FileInputStream;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.io.FileOutputStream;
import java.nio.file.Path;
import mw.namenode.MWFileMetaData;
import mw.namenode.MWFileMetaData.BlockMetaData;
import mw.namenode.MWFileMetaData.DataNodeAddress;
import java.util.List;
import javax.ws.rs.core.GenericType;
import mw.namenode.MWFileMetaData.FileBasicInfo;
import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedList;
import javax.ws.rs.client.Client;
import javax.ws.rs.client.ClientBuilder;
import javax.ws.rs.client.WebTarget;
import javax.ws.rs.client.Entity;
import javax.ws.rs.core.Response.Status;
import javax.ws.rs.core.Response.Status.Family;
import javax.ws.rs.core.Response;
import javax.ws.rs.ProcessingException;
import javax.ws.rs.core.MediaType;

public class MWDFSClient {
  // JAX-RS HTTP Client to reach namenode specified at command line
  private final WebTarget namenode;
  private final Client client;

  public MWDFSClient(String namenode_str) {
    this.client = ClientBuilder.newClient();
    namenode = client.target("http://" + namenode_str + "/namenode");
  }

  // ##############################
  // # LOW-LEVEL PROTOCOL HELPERS #
  // ##############################

  private void uploadBlock(String host, int port, String blockId, byte[] data) throws MWWebServiceException {
    WebTarget dataNodeTarget = client
        .target("http://" + host + ":" + port)
        .path("datablock")
        .path(blockId);

    try(Response response = dataNodeTarget.request()
        .post(Entity.entity(data, MediaType.APPLICATION_OCTET_STREAM))){
          if (response.getStatusInfo().getFamily() != Response.Status.Family.SUCCESSFUL) {
        throw new MWWebServiceException("Failed to upload block " + blockId + " to " + host + ":" + port);
      }
    }catch (ProcessingException e) {
        throw new MWWebServiceException(
            "Connection failed: " + e.getMessage()
        );
    }
  }

  private byte[] downloadBlock(String host, int port, String blockId) throws MWWebServiceException {
    WebTarget dataNodeTarget = client
        .target("http://" + host + ":" + port)
        .path("datablock")
        .path(blockId);

    try(Response response = dataNodeTarget.request().get()){
      if (response.getStatus() != 200) {
        throw new MWWebServiceException("Failed to download block " + blockId + " from " + host + ":" + port);
      }
      return response.readEntity(byte[].class);
    }catch (ProcessingException e) {
        throw new MWWebServiceException(
            "Connection failed: " + e.getMessage()
        );
    }
    
  }

  // ###########################
  // # COMMAND IMPLEMENTATIONS #
  // ###########################

  private void listFiles() throws MWWebServiceException {
    try(Response response = namenode.request(MediaType.APPLICATION_JSON).get()){
      if (response.getStatus() != 200) {
        throw new MWWebServiceException("Failed to list files");
      }

      response.readEntity(new GenericType<List<FileBasicInfo>>() {
      })
          .forEach(f -> System.out.println(
              f.fileName + " (" + f.fileSize + " bytes)"));
    }catch (ProcessingException e) {
        throw new MWWebServiceException(
            "Connection failed: " + e.getMessage()
        );
    }
  }

  private void uploadFile(String path, int replicas) throws MWWebServiceException {
    String fileName = Path.of(path).getFileName().toString();
    String leaseID = applyLease(path,replicas);

    AtomicReference<MWWebServiceException> renewError = new AtomicReference<>();

    ScheduledExecutorService scheduler = ScheduledRenewLease(leaseID, fileName, renewError);

    try {
      readAndUpload(leaseID, path, renewError,replicas);

    } catch (IOException | MWWebServiceException | ProcessingException e) {
      throw new MWWebServiceException("Upload failed: " + e.getMessage());

    } finally {
      scheduler.shutdownNow();

      // Release lease
      try (Response response = namenode.path(fileName)
          .path("unlock")
          .queryParam("leaseId", leaseID)
          .request()
          .post(null)) {

        if (response.getStatus() != 200) {
          System.err.println("Failed to release lease");
        }

      } catch (ProcessingException e) {
        System.err.println("Unlock failed: " + e.getMessage());
      }
    }
  }

  private void readAndUpload(
      String leaseID,
      String path,
      AtomicReference<MWWebServiceException> renewError,
    int replicas)
      throws MWWebServiceException, IOException {

    String fileName = Path.of(path).getFileName().toString();

    try (FileInputStream in = new FileInputStream(path)) {
      byte[] data;

      while ((data = in.readNBytes(1024 * 1024)).length > 0) {

        // 1. Check lease
        if (renewError.get() != null) {
          throw renewError.get();
        }

        // 2. Allocate block
        BlockMetaData block;

        try (Response response = namenode.path(fileName)
            .path("alloc")
            .request()
            .post(null)) {

          if (response.getStatus() != 200) {
            throw new MWWebServiceException("Allocation failed");
          }

          block = response.readEntity(BlockMetaData.class);
        }

        // 3. Upload block
        // DataNodeAddress node = block.locations.get(0);

        // uploadBlock(
        //     node.host,
        //     node.port,
        //     block.blockId,
        //     data);
        for (DataNodeAddress node : block.locations) {
          uploadBlock(node.host, node.port, block.blockId, data);
        }

        // 4. Check lease again
        if (renewError.get() != null) {
          throw renewError.get();
        }

        // 5. Commit metadata
        try (Response response = namenode.path(fileName)
            .path("commit")
            .queryParam("leaseId", leaseID)
            .queryParam("size", data.length)
            .request()
            .post(Entity.entity(block, MediaType.APPLICATION_JSON))) {

          if (response.getStatus() != 200) {
            throw new MWWebServiceException(
                "Failed to commit block " + block.blockId);
          }
        }
      }
    }
  }

  private String applyLease(String path,int replicas) throws MWWebServiceException{
    String fileName = Path.of(path).getFileName().toString();
    try (Response response = namenode
        .path(fileName)
        .path("lock")
        .queryParam("replicas", replicas)
        .request()
        .post(null)) {

      if (response.getStatus() != 200) {
        throw new MWWebServiceException("Failed to acquire lease");
      }

      return response.readEntity(String.class);
    }
  }

  private ScheduledExecutorService ScheduledRenewLease(String leaseID,String fileName,
      AtomicReference<MWWebServiceException> renewError) throws MWWebServiceException{
    ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        scheduler.scheduleAtFixedRate(() -> {
          if (renewError.get() != null)
            return;
           try (Response response = namenode
              .path(fileName)
              .path("lock")
              .queryParam("leaseId", leaseID)
              .request()
              .post(null)) {

            if (response.getStatus() != 200) {
              renewError.set(new MWWebServiceException(
                  "Failed to renew lease"));
            }

          } catch (ProcessingException e) {
            renewError.set(new MWWebServiceException(
                "Renew failed: " + e.getMessage()));
          }
            // 检查续期是否成功
        }, 20, 20, TimeUnit.SECONDS);
      return scheduler;
  }

  

  private void downloadFile(String path) throws MWWebServiceException {
    try (Response response = namenode.path(path).request().get()) {

      if (response.getStatus() != 200) {
        throw new MWWebServiceException("File not found");
      }

      MWFileMetaData metaData = response.readEntity(MWFileMetaData.class);

      try (FileOutputStream out = new FileOutputStream("./" + metaData.fileBasicInfo.fileName)) {

        for (BlockMetaData block : metaData.blocks) {
          
          for(int i = 0; i < block.locations.size(); i++){
            byte[] res = null;
              DataNodeAddress node = block.locations.get(i);
              try{
                res = downloadBlock(node.host, node.port, block.blockId);
                out.write(res);
                break;
              }catch (MWWebServiceException e) {
                System.err.println("Failed to download block " + block.blockId + " from " + node.host + ":" + node.port);
                if(i == block.locations.size() - 1){
                  throw new MWWebServiceException("Failed to download block " + block.blockId + " from all locations");
                }
              }
           }
          }
      }

    } catch (IOException | ProcessingException e) {
      throw new MWWebServiceException(e.getMessage());
    }
  }

  private void removeFile(String path) throws MWWebServiceException {
    try(Response response = namenode.path(path).request().delete()) {
      if (response.getStatus() == 200){
        System.out.println(path + " file deleted!");
      }else{
        throw new MWWebServiceException("remove file failed!");
      }
    } catch (ProcessingException e) {
      throw new MWWebServiceException(
          "Connection failed: " + e.getMessage());
    }
  }

  // #########
  // # SHELL #
  // #########

  public void shell() {
    // Create input reader and process commands
    BufferedReader commandLine = new BufferedReader(new InputStreamReader(System.in));
    while (true) {
      // Print prompt
      System.out.print("[DFS]> ");
      System.out.flush();

      // Read next line
      String command;
      try {
        command = commandLine.readLine();
      } catch (IOException ioe) {
        break;
      }
      if (command == null) break;
      if (command.isEmpty()) continue;

      // Prepare command
      String[] args = splitUnescapeArgs(command);
      if (args.length == 0) continue;
      args[0] = args[0].toLowerCase();

      try {
        // Process command
        boolean loop = processCommand(args);
        if (!loop) break;
      } catch (IllegalArgumentException iae) {
        System.err.println(iae.getMessage());
      } catch (MWWebServiceException wse) {
        System.err.println("Web service error: " + wse.getMessage());
      }
    }

    // Close input reader
    try {
      commandLine.close();
    } catch (IOException ioe) {
      // Ignore
    }
  }

  // Internal function for argument parsing. Do not use.
  private static String[] splitUnescapeArgs(String x) {
    boolean quoted = false, escaping = false;
    LinkedList<String> result = new LinkedList<>();
    StringBuilder sb = new StringBuilder();

    for (int i = 0; i < x.length(); i++) {
      Character c = x.charAt(i);

      if (escaping) {
        escaping = false;
        sb.append(c);
        continue;
      }

      if (c == '\\') {
        escaping = true;
        continue;
      }
      if (c == '"') {
        quoted = !quoted;
        continue;
      }
      if (Character.isWhitespace(c) && !quoted) {
        if (sb.length() == 0) continue;

        result.add(sb.toString());
        sb = new StringBuilder();
        continue;
      }
      sb.append(c);
    }
    if (sb.length() > 0) result.add(sb.toString());
    return result.toArray(new String[0]);
  }

  private boolean processCommand(String[] args) throws MWWebServiceException {
    switch (args[0]) {
      case "help":
      case "h":
        System.out.println(
            "The following commands are available:\n"
                + "  help                     Print this text\n"
                + "  list                     List current directory content\n"
                + "  upload <file> [replicas] Uploads file to current directory\n"
                + "  download <file>          Download given file\n"
                + "  remove <file>            Delete given file\n"
                + "  quit                     Exit this program");
        break;
      case "list":
      case "ls":
        if (args.length > 1) throw new IllegalArgumentException("Usage: list");
        listFiles();
        break;
      case "upload":
      case "up":
      case "u":
        if (args.length < 2 || args.length > 3)
          throw new IllegalArgumentException("Usage: upload <file> [replicas]");

        int replicas = 1;
        if (args.length == 3) replicas = tryParseInt(args[2], -1);
        if (replicas < 1 || replicas > 100) {
          throw new IllegalArgumentException("Bad number of replicas specified.");
        }

        uploadFile(args[1], replicas);
        break;
      case "download":
      case "down":
      case "d":
        if (args.length != 2) throw new IllegalArgumentException("Usage: download <file>");
        downloadFile(args[1]);
        break;
      case "remove":
      case "rm":
        if (args.length != 2) throw new IllegalArgumentException("Usage: remove <file>");
        removeFile(args[1]);
        break;
      case "exit":
      case "quit":
      case "x":
      case "q":
        return false;
      default:
        throw new IllegalArgumentException(
            "Unknown command: " + args[0] + "\nUse \"help\" to list available commands");
    }
    return true;
  }

  @SuppressWarnings("SameParameterValue")
  private static int tryParseInt(String str, int fallback) {
    try {
      return Integer.parseInt(str);
    } catch (NumberFormatException ignore) {
    }
    return fallback;
  }

  public static void main(String[] args) {
    if (args.length != 1) {
      System.err.println("Usage: MWDFSClient <namenode>");
      System.exit(1);
    }

    new MWDFSClient(args[0]).shell();
  }
}
