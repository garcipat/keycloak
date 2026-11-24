package org.keycloak.tests.scim.tck;

import java.util.List;

import jakarta.ws.rs.core.Response.Status;

import org.keycloak.models.utils.KeycloakModelUtils;
import org.keycloak.organization.OrganizationProvider;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.OrganizationRepresentation;
import org.keycloak.scim.client.ScimClient;
import org.keycloak.scim.protocol.request.PatchRequest;
import org.keycloak.scim.protocol.response.ListResponse;
import org.keycloak.scim.resource.group.Group;
import org.keycloak.scim.resource.group.Member;
import org.keycloak.scim.resource.user.User;
import org.keycloak.testframework.annotations.KeycloakIntegrationTest;
import org.keycloak.testframework.remote.runonserver.InjectRunOnServer;
import org.keycloak.testframework.remote.runonserver.RunOnServerClient;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@KeycloakIntegrationTest
public class OrganizationGroupTest extends AbstractOrganizationScimTest {

    @InjectRunOnServer
    RunOnServerClient runOnServer;

    @Test
    public void testCreatedGroupIsOrganizationGroup() {
        Group created = organizationA().groups().create(newGroup());

        assertEquals(List.of(created.getId()), organizationGroupIds(orgA));
        assertTrue(organizationGroupIds(orgB).isEmpty());
        assertTrue(realm.admin().groups().groups().isEmpty());
        assertTrue(created.getMeta().getLocation().contains("/scim/organizations/" + orgA.getAlias() + "/v2/Groups/" + created.getId()));
    }

    @Test
    public void testSameNameInTwoOrganizationsAndConflictWithinOne() {
        Group group = newGroup();

        organizationA().groups().create(group);
        organizationB().groups().create(group);

        assertStatus(Status.CONFLICT, () -> organizationA().groups().create(group));
        assertEquals(1, organizationA().groups().getAll("displayName eq \"" + group.getDisplayName() + "\"").getTotalResults());
    }

    @Test
    public void testOnlyGroupsOfOrganizationAreVisible() {
        Group groupA = organizationA().groups().create(newGroup());
        Group groupB = organizationB().groups().create(newGroup());
        GroupRepresentation realmGroup = new GroupRepresentation();
        realmGroup.setName(KeycloakModelUtils.generateId());
        realm.admin().groups().add(realmGroup).close();

        ListResponse<Group> groups = organizationA().groups().getAll("displayName pr");

        assertEquals(1, groups.getTotalResults());
        assertEquals(List.of(groupA.getId()), groups.getResources().stream().map(Group::getId).toList());
        assertNull(organizationA().groups().get(groupB.getId()));
        assertStatus(Status.NOT_FOUND, () -> organizationA().groups().patch(groupB.getId(), PatchRequest.create().replace("displayName", "changed").build()));
        assertStatus(Status.NOT_FOUND, () -> organizationA().groups().delete(groupB.getId()));
        assertEquals(List.of(groupB.getId()), organizationGroupIds(orgB));
    }

    @Test
    public void testInternalOrganizationGroupIsNotReachable() {
        String organizationId = orgA.getId();
        String internalGroupId = runOnServer.fetch(session -> {
            OrganizationProvider organizations = session.getProvider(OrganizationProvider.class);
            return organizations.getOrganizationGroup(organizations.getById(organizationId)).getId();
        }, String.class);

        assertNotNull(internalGroupId);
        assertNull(organizationA().groups().get(internalGroupId));
        assertStatus(Status.NOT_FOUND, () -> organizationA().groups().patch(internalGroupId, PatchRequest.create().replace("displayName", "changed").build()));
        assertStatus(Status.NOT_FOUND, () -> organizationA().groups().delete(internalGroupId));
    }

    @Test
    public void testEntraProvisioningFlow() {
        ScimClient organizationA = organizationA();
        User member = organizationA.users().create(newUser());
        Group group = organizationA.groups().create(newGroup());

        PatchRequest addMember = PatchRequest.create()
                .add("members", "[{\"value\":\"" + member.getId() + "\"}]").build();
        organizationA.groups().patch(group.getId(), addMember);
        organizationA.groups().patch(group.getId(), addMember);
        assertEquals(List.of(member.getId()), memberIds(organizationA.groups().get(group.getId(), List.of("members"))));
        assertEquals(List.of(member.getUserName()), organizationGroupMembers(orgA, group.getId()));

        organizationA.groups().patch(group.getId(), PatchRequest.create().replace("displayName", "Renamed").build());
        assertEquals("Renamed", organizationA.groups().get(group.getId(), null, List.of("members")).getDisplayName());

        organizationA.groups().patch(group.getId(), PatchRequest.create()
                .remove("members[value eq \"" + member.getId() + "\"]").build());
        assertTrue(organizationGroupMembers(orgA, group.getId()).isEmpty());
        assertTrue(isMember(orgA, member.getId()));

        organizationA.groups().delete(group.getId());
        assertTrue(organizationGroupIds(orgA).isEmpty());
    }

    @Test
    public void testOnlyMembersOfOrganizationCanJoin() {
        Group group = organizationA().groups().create(newGroup());
        User memberOfB = organizationB().users().create(newUser());
        String realmUserId = createRealmUser();

        for (String id : List.of(memberOfB.getId(), realmUserId)) {
            assertStatus(Status.BAD_REQUEST, () -> organizationA().groups().patch(group.getId(), PatchRequest.create()
                    .add("members", "[{\"value\":\"" + id + "\"}]").build()));
        }

        assertTrue(organizationGroupMembers(orgA, group.getId()).isEmpty());
    }

    @Test
    public void testOtherOrganizationAndRealmEndpointAreForbidden() {
        assertStatus(Status.FORBIDDEN, () -> clientA.organization(orgB.getAlias()).groups().create(newGroup()));
        assertStatus(Status.FORBIDDEN, () -> clientA.organization(orgB.getAlias()).groups().getAll("displayName pr"));
        assertStatus(Status.FORBIDDEN, () -> clientA.groups().create(newGroup()));
    }

    @Test
    public void testRealmEndpointDoesNotExposeOrganizationGroups() {
        Group group = organizationA().groups().create(newGroup());

        assertNull(client.groups().get(group.getId()));
        assertEquals(0, client.groups().getAll("displayName eq \"" + group.getDisplayName() + "\"").getTotalResults());
    }

    private Group newGroup() {
        Group group = new Group();
        group.setDisplayName(KeycloakModelUtils.generateId());
        return group;
    }

    private List<String> organizationGroupIds(OrganizationRepresentation organization) {
        return organization(organization).groups().getAll(null, null, null, null, null, true, false).stream().map(GroupRepresentation::getId).toList();
    }

    private List<String> organizationGroupMembers(OrganizationRepresentation organization, String groupId) {
        return organization(organization).groups().group(groupId).getMembers(null, null, null).stream().map(user -> user.getUsername()).toList();
    }

    private static List<String> memberIds(Group group) {
        return group.getMembers() == null ? List.of() : group.getMembers().stream().map(Member::getValue).toList();
    }
}
