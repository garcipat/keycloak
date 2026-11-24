package org.keycloak.scim.model.group;

import java.util.List;
import java.util.stream.Stream;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

import org.keycloak.models.GroupModel;
import org.keycloak.models.GroupModel.Type;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.jpa.entities.GroupEntity;
import org.keycloak.scim.resource.ScimOrganizationContext;

/**
 * Manages the groups of a single organization. Groups are created as top-level organization groups, and only groups
 * of the organization are visible. The internal group that holds every member of the organization is never exposed.
 */
public class OrganizationGroupResourceTypeProvider extends GroupResourceTypeProvider {

    private final ScimOrganizationContext organization;

    public OrganizationGroupResourceTypeProvider(KeycloakSession session, ScimOrganizationContext organization) {
        super(session);
        this.organization = organization;
    }

    @Override
    protected GroupModel createModel(String name) {
        return organization.createGroup(name);
    }

    @Override
    protected boolean isManagedGroup(GroupModel model) {
        return organization.isGroupOf(model);
    }

    @Override
    protected Stream<GroupModel> getUnfilteredGroups(RealmModel realm, int firstResult, int maxResults) {
        return organization.getTopLevelGroups(firstResult, maxResults);
    }

    @Override
    protected long countUnfilteredGroups(RealmModel realm) {
        return organization.getTopLevelGroups(null, null).count();
    }

    @Override
    protected List<Predicate> getScopePredicates(CriteriaBuilder cb, CriteriaQuery<?> query, Root<GroupEntity> root) {
        return List.of(
                cb.equal(root.get("realm"), session.getContext().getRealm().getId()),
                cb.equal(root.get("type"), Type.ORGANIZATION.intValue()),
                cb.equal(root.get("organization").get("id"), organization.getOrganization().getId()),
                cb.equal(root.get("parentId"), organization.getOrganizationGroup().getId()));
    }
}
