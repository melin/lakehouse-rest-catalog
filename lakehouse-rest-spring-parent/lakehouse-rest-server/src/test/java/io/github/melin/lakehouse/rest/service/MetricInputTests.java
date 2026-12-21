package io.github.melin.lakehouse.rest.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.github.melin.lakehouse.rest.domain.entity.CatalogEntity;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import io.github.melin.lakehouse.rest.preview.*;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.CatalogFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MetricInputTests {
    @Test void partialReadsNeverBecomeCounts() {
        var factory = mock(PreviewTableFactory.class);
        var input = mock(PreviewTable.class);
        var target = new PreviewTarget(new TableEntity(),new CatalogEntity(),"db");
        when(factory.format()).thenReturn(CatalogFormat.PAIMON);
        when(factory.open(target,null)).thenReturn(input);
        when(input.snapshotId()).thenReturn(1L);
        when(input.columns()).thenReturn(List.of(new PreviewColumn("id","STRING",PreviewColumn.Kind.TEXT,false,false)));
        var reader = new TablePreviewService(null,null,null,List.of(factory),null,null);
        List<List<Object>> rows = List.of(List.of("A"));
        when(input.readMetric(any(),any())).thenReturn(
                new PreviewChunk(rows,1,1,1,false,1,0),
                new PreviewChunk(rows,1,1,1,true,1,0,true),
                new PreviewChunk(rows,1,Long.MAX_VALUE,1,true,1,0),
                new PreviewChunk(rows,1,1,1,true,1,0));
        for (int i=0;i<3;i++)
            assertThrows(ApiException.class,() -> reader.metricRows(target,List.of("id"),Map.of("id",1),null));
        assertEquals(rows,reader.metricRows(target,List.of("id"),Map.of("id",1),null).rows());
        verify(input,times(4)).close();
    }
}
