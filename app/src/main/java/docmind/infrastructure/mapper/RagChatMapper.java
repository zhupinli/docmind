package docmind.infrastructure.mapper;

import docmind.modules.knowledgebase.model.KnowledgeBaseEntity;
import docmind.modules.knowledgebase.model.KnowledgeBaseListItemDTO;
import docmind.modules.knowledgebase.model.RagChatDTO.MessageDTO;
import docmind.modules.knowledgebase.model.RagChatDTO.SessionDTO;
import docmind.modules.knowledgebase.model.RagChatDTO.SessionDetailDTO;
import docmind.modules.knowledgebase.model.RagChatDTO.SessionListItemDTO;
import docmind.modules.knowledgebase.model.RagChatMessageEntity;
import docmind.modules.knowledgebase.model.RagChatSessionEntity;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.Named;
import org.mapstruct.ReportingPolicy;

import java.util.Collection;
import java.util.List;

/**
 * RAG chat entity to DTO mapper.
 */
@Mapper(
    componentModel = MappingConstants.ComponentModel.SPRING,
    unmappedTargetPolicy = ReportingPolicy.IGNORE,
    uses = KnowledgeBaseMapper.class
)
public interface RagChatMapper {

  @Mapping(target = "knowledgeBaseIds", source = "session", qualifiedByName = "extractKnowledgeBaseIds")
  SessionDTO toSessionDTO(RagChatSessionEntity session);

  @Mapping(target = "type", source = "message", qualifiedByName = "getTypeString")
  MessageDTO toMessageDTO(RagChatMessageEntity message);

  List<MessageDTO> toMessageDTOList(List<RagChatMessageEntity> messages);

  @Named("extractKnowledgeBaseNames")
  default List<String> extractKnowledgeBaseNames(Collection<KnowledgeBaseEntity> knowledgeBases) {
    if (knowledgeBases == null) {
      return List.of();
    }
    return knowledgeBases.stream()
        .map(KnowledgeBaseEntity::getName)
        .toList();
  }

  @Named("extractKnowledgeBaseIds")
  default List<Long> extractKnowledgeBaseIds(RagChatSessionEntity session) {
    return session.getKnowledgeBaseIds();
  }

  @Named("getTypeString")
  default String getTypeString(RagChatMessageEntity message) {
    return message.getTypeString();
  }

  @Mapping(target = "knowledgeBaseNames", source = "session.knowledgeBases", qualifiedByName = "extractKnowledgeBaseNames")
  @Mapping(target = "isPinned", source = "session", qualifiedByName = "getIsPinnedWithDefault")
  SessionListItemDTO toSessionListItemDTO(RagChatSessionEntity session);

  @Named("getIsPinnedWithDefault")
  default Boolean getIsPinnedWithDefault(RagChatSessionEntity session) {
    return session.getIsPinned() != null ? session.getIsPinned() : false;
  }

  default SessionDetailDTO toSessionDetailDTO(
      RagChatSessionEntity session,
      List<RagChatMessageEntity> messages,
      List<KnowledgeBaseListItemDTO> knowledgeBases
  ) {
    List<MessageDTO> messageDTOs = toMessageDTOList(messages);
    return new SessionDetailDTO(
        session.getId(),
        session.getTitle(),
        knowledgeBases,
        messageDTOs,
        session.getCreatedAt(),
        session.getUpdatedAt()
    );
  }
}
