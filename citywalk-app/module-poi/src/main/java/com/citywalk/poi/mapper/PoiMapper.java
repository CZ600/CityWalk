package com.citywalk.poi.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.citywalk.poi.domain.PoiEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface PoiMapper extends BaseMapper<PoiEntity> {

    /**
     * 矩形范围(包围盒)检索:利用 idx_lng_lat 索引。
     * 这是 Redis GEO 不可用时的 DB 兜底路径(docs/06 §3 降级链:geo → 直查空间索引)。
     */
    @Select("""
            SELECT * FROM poi
            WHERE status = 1
              AND lng BETWEEN #{minLng} AND #{maxLng}
              AND lat BETWEEN #{minLat} AND #{maxLat}
            LIMIT #{limit}
            """)
    List<PoiEntity> searchInBox(@Param("minLng") double minLng,
                                @Param("maxLng") double maxLng,
                                @Param("minLat") double minLat,
                                @Param("maxLat") double maxLat,
                                @Param("limit") int limit);

    /** 布隆重建用:主键游标分页,只取 id 列,千万级全表扫也不拉爆内存(W3) */
    @Select("""
            SELECT poi_id FROM poi
            WHERE poi_id > #{lastId} AND status != 3
            ORDER BY poi_id
            LIMIT #{limit}
            """)
    List<Long> selectIdsAfter(@Param("lastId") long lastId, @Param("limit") int limit);
}
