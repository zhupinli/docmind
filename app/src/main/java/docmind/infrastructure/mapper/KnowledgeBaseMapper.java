package docmind.infrastructure.mapper;

import docmind.modules.knowledgebase.model.KnowledgeBaseEntity;
import docmind.modules.knowledgebase.model.KnowledgeBaseListItemDTO;
import org.mapstruct.Mapper;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

import java.util.List;

/**
 * Knowledge-base entity to DTO mapper.
 */
@Mapper(
    componentModel = MappingConstants.ComponentModel.SPRING,
    unmappedTargetPolicy = ReportingPolicy.IGNORE
)
public interface KnowledgeBaseMapper {

  KnowledgeBaseListItemDTO toListItemDTO(KnowledgeBaseEntity entity);

  List<KnowledgeBaseListItemDTO> toListItemDTOList(List<KnowledgeBaseEntity> entities);
}
