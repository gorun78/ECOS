package com.chinacreator.gzcm.engine.ontology.service;

import com.chinacreator.gzcm.engine.ontology.dto.OntologyEntitySaveDTO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyPropertySaveDTO;
import com.chinacreator.gzcm.engine.ontology.model.OntologyEntity;
import com.chinacreator.gzcm.engine.ontology.model.OntologyProperty;
import com.chinacreator.gzcm.engine.ontology.model.OntologyRelationship;
import com.chinacreator.gzcm.engine.ontology.repository.OntologyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * OW-001 验收测试 — 父子归属校验（IDOR 防护）。
 *
 * <p>修复前实测缺陷：Controller 路径里的 {@code ontologyId}/{@code entityId} 从不参与归属校验，
 * 携带 A 本体的路径可修改/删除 B 本体的实体或属性（跨父伪造父 ID）。
 * 本测试锁定三条腿：实体、属性、关系。</p>
 */
class OntologyOwnershipGuardTest {

    private OntologyRepository repository;
    private OntologyService service;

    @BeforeEach
    void setUp() {
        repository = mock(OntologyRepository.class);
        // entityToVO 读 mappingStore.store；测试不关心映射，给空表即可
        var mappingStore = new com.chinacreator.gzcm.engine.ontology.repository.OntologyMappingStore();
        service = new OntologyService(repository, mappingStore);
    }

    private OntologyEntity entity(String id, String ontologyId) {
        OntologyEntity e = new OntologyEntity();
        e.setId(id);
        e.setOntologyId(ontologyId);
        e.setCode("c-" + id);
        e.setName("n-" + id);
        return e;
    }

    @Test
    @DisplayName("更新实体：跨本体伪造父 ID → 403（且不发生任何写操作）")
    void updateEntityCrossOntologyRejected() {
        when(repository.findEntityById("e-B")).thenReturn(Optional.of(entity("e-B", "ont-B")));

        OntologyService.OwnershipViolationException ex = assertThrows(
                OntologyService.OwnershipViolationException.class,
                () -> service.updateEntityOwned("ont-A", "e-B", new OntologyEntitySaveDTO()));
        assertTrue(ex.getMessage().startsWith("ONT-403"));
        verify(repository, never()).updateEntity(anyString(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("更新实体：同本体 → 放行")
    void updateEntitySameOntologyAllowed() {
        OntologyEntitySaveDTO dto = new OntologyEntitySaveDTO();
        dto.setCode("c1");
        dto.setName("n1");
        when(repository.findEntityById("e-A")).thenReturn(Optional.of(entity("e-A", "ont-A")));
        when(repository.updateEntity(anyString(), any(), any(), any(), any())).thenReturn(1);

        assertTrue(service.updateEntityOwned("ont-A", "e-A", dto).isPresent());
        verify(repository).updateEntity(eq("e-A"), eq("c1"), eq("n1"), any(), any());
    }

    @Test
    @DisplayName("删除实体：跨本体 → 403 且零级联（防半删）")
    void deleteEntityCrossOntologyRejected() {
        when(repository.findEntityById("e-B")).thenReturn(Optional.of(entity("e-B", "ont-B")));

        assertThrows(OntologyService.OwnershipViolationException.class,
                () -> service.deleteEntityOwned("ont-A", "e-B"));
        verify(repository, never()).deletePropertiesByEntity(anyString());
        verify(repository, never()).deleteRelationshipsByEntity(anyString());
        verify(repository, never()).deleteEntity(anyString());
    }

    @Test
    @DisplayName("更新属性：挂在别的实体上 → 403，且不落库")
    void updatePropertyCrossEntityRejected() {
        OntologyProperty p = new OntologyProperty();
        p.setId("p-B");
        p.setEntityId("e-B");
        when(repository.findPropertyById("p-B")).thenReturn(Optional.of(p));

        assertThrows(OntologyService.OwnershipViolationException.class,
                () -> service.updatePropertyOwned("e-A", "p-B", new OntologyPropertySaveDTO()));
        verify(repository, never()).updatePropertyFull(anyString(), any());
    }

    @Test
    @DisplayName("删除属性：挂在别的实体上 → 403，且不删除")
    void deletePropertyCrossEntityRejected() {
        OntologyProperty p = new OntologyProperty();
        p.setId("p-B");
        p.setEntityId("e-B");
        when(repository.findPropertyById("p-B")).thenReturn(Optional.of(p));

        assertThrows(OntologyService.OwnershipViolationException.class,
                () -> service.deletePropertyOwned("e-A", "p-B"));
        verify(repository, never()).deleteProperty(anyString());
    }

    @Test
    @DisplayName("删除关系：关系不涉及路径实体 → 403")
    void deleteRelationshipNotInvolvedRejected() {
        OntologyRelationship r = new OntologyRelationship();
        r.setId("r-B");
        r.setSourceEntityId("e-X");
        r.setTargetEntityId("e-Y");
        when(repository.findRelationshipById("r-B")).thenReturn(Optional.of(r));

        assertThrows(OntologyService.OwnershipViolationException.class,
                () -> service.deleteRelationshipOwned("e-A", "r-B"));
        verify(repository, never()).deleteRelationship(anyString());
    }

    @Test
    @DisplayName("创建关系：跨本体连边 → 403")
    void createRelationshipCrossOntologyRejected() {
        when(repository.findEntityById("e-A")).thenReturn(Optional.of(entity("e-A", "ont-A")));
        when(repository.findEntityById("e-B")).thenReturn(Optional.of(entity("e-B", "ont-B")));

        var dto = new com.chinacreator.gzcm.engine.ontology.dto.OntologyRelationshipSaveDTO();
        dto.setTargetEntityId("e-B");
        assertThrows(OntologyService.OwnershipViolationException.class,
                () -> service.createRelationship("e-A", dto));
        verify(repository, never()).insertRelationship(any());
    }

    @Test
    @DisplayName("OW-004：未知关系类型显式 400，不静默降级为 ONE_TO_MANY")
    void unknownRelationshipTypeRejected() {
        when(repository.findEntityById("e-A")).thenReturn(Optional.of(entity("e-A", "ont-A")));
        when(repository.findEntityById("e-B")).thenReturn(Optional.of(entity("e-B", "ont-A")));

        var dto = new com.chinacreator.gzcm.engine.ontology.dto.OntologyRelationshipSaveDTO();
        dto.setTargetEntityId("e-B");
        dto.setRelationshipType("MESSY");
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.createRelationship("e-A", dto));
        assertTrue(ex.getMessage().startsWith("ONT-030"));
        verify(repository, never()).insertRelationship(any());
    }
}
