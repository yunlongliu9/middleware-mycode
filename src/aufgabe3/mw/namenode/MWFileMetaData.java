package mw.namenode;

import java.util.List;

import mw.namenode.MWFileMetaData.BlockMetaData;
import mw.namenode.MWFileMetaData.DataNodeAddress;
import mw.namenode.MWFileMetaData.FileBasicInfo;
import javax.json.bind.annotation.JsonbTransient;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.ArrayList;
import java.util.HashMap;
public class MWFileMetaData {

    public static class DataNodeAddress {
        public String host;
        public int port;
    }

    public static class BlockMetaData {
        public String blockId;
        public List<DataNodeAddress> locations = new ArrayList<>();//replication : one data but multiple replicas
    }   

    public static class FileBasicInfo {
        public String fileName;
        public long fileSize;
        public int replicas = 1;
    }
    public FileBasicInfo fileBasicInfo;
    public List<BlockMetaData> blocks = new ArrayList<>();

    @JsonbTransient
    public String leaseId;

    @JsonbTransient 
    public long leaseExpirationTime;

    public boolean hasValidLease() {
        return leaseId != null
                && System.currentTimeMillis() < leaseExpirationTime;
    }

}
