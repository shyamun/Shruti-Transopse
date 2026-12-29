# Makes the class server on Oracle Cloud's free plan. The "Deploy to Oracle Cloud" button in the README runs
# this. schema.yaml describes the form that Oracle shows first.

terraform {
  required_version = ">= 1.5.0"
  required_providers {
    oci = {
      source  = "oracle/oci"
      version = ">= 6.0.0"
    }
  }
}

provider "oci" {
  region = var.region
}

# Oracle fills in these three.
variable "tenancy_ocid" { type = string }
variable "compartment_ocid" { type = string }
variable "region" { type = string }

variable "google_client_id" {
  type = string
  validation {
    condition     = can(regex("^[0-9]+-[a-z0-9]+\\.apps\\.googleusercontent\\.com$", var.google_client_id))
    error_message = "This isn't a Google client ID. It looks like 123-abc.apps.googleusercontent.com."
  }
}

variable "owner" {
  type = string
  validation {
    condition     = can(regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", var.owner))
    error_message = "This isn't an email address."
  }
}

variable "server_type" {
  type    = string
  default = "VM.Standard.A1.Flex"
}

variable "data_centre" {
  type    = number
  default = 1
}

variable "ssh_key" {
  type    = string
  default = ""
}

locals {
  host = "${replace(oci_core_public_ip.server.ip_address, ".", "-")}.sslip.io"

  open_ports = {
    "Web pages and certificates"                            = { protocol = "6", port = 80 }
    "Joining, and calls on networks that block other ports" = { protocol = "6", port = 443 }
    "Calls on networks that block UDP"                      = { protocol = "6", port = 7881 }
    "Calls on networks that only allow well-known ports"    = { protocol = "17", port = 443 }
    "Calls"                                                 = { protocol = "17", port = 7882 }
  }

  # A region has one to three data centres, and not all of them have every type of server.
  data_centres = data.oci_identity_availability_domains.all.availability_domains[*].name
  suitable     = [for name in local.data_centres : name if contains(data.oci_core_shapes.offered[name].shapes[*].name, var.server_type)]

  files = ["compose.yaml", "Caddyfile", "certificates.caddy", "setup.sh", "passes/Dockerfile", "passes/.dockerignore", "passes/requirements.txt", "passes/passes.py", "passes/join.html"]

  # What the server does when it starts for the first time.
  first_start = join("\n", ["#cloud-config", yamlencode({
    write_files = [for name in local.files : {
      path        = "/opt/shruti-call/${name}"
      encoding    = "gz+b64"
      content     = base64gzip(file("${path.module}/${name}"))
      permissions = endswith(name, ".sh") ? "0755" : "0644"
    }]
    # Nobody is watching, so if a download fails, try again.
    runcmd = [[
      "sh", "-c", "for try in 1 2 3 4 5; do \"$@\" && break; sleep 60; done", "setup",
      "/opt/shruti-call/setup.sh", var.google_client_id, var.owner,
    ]]
  })])
}

data "oci_identity_availability_domains" "all" {
  compartment_id = var.tenancy_ocid
}

data "oci_core_shapes" "offered" {
  for_each            = toset(local.data_centres)
  compartment_id      = var.compartment_ocid
  availability_domain = each.key
}

data "oci_core_images" "ubuntu" {
  compartment_id           = var.compartment_ocid
  operating_system         = "Canonical Ubuntu"
  operating_system_version = "24.04"
  shape                    = var.server_type
  sort_by                  = "TIMECREATED"
  sort_order               = "DESC"
}

resource "oci_core_vcn" "network" {
  compartment_id = var.compartment_ocid
  display_name   = "Shruti Call"
  cidr_blocks    = ["10.0.0.0/16"]
}

resource "oci_core_internet_gateway" "internet" {
  compartment_id = var.compartment_ocid
  vcn_id         = oci_core_vcn.network.id
  display_name   = "Shruti Call"
}

resource "oci_core_default_route_table" "routes" {
  manage_default_resource_id = oci_core_vcn.network.default_route_table_id
  route_rules {
    destination       = "0.0.0.0/0"
    network_entity_id = oci_core_internet_gateway.internet.id
  }
}

resource "oci_core_default_security_list" "firewall" {
  manage_default_resource_id = oci_core_vcn.network.default_security_list_id

  egress_security_rules {
    destination = "0.0.0.0/0"
    protocol    = "all"
  }

  dynamic "ingress_security_rules" {
    for_each = merge(local.open_ports, var.ssh_key == "" ? {} : { "SSH" = { protocol = "6", port = 22 } })
    content {
      source      = "0.0.0.0/0"
      description = ingress_security_rules.key
      protocol    = ingress_security_rules.value.protocol
      dynamic "tcp_options" {
        for_each = ingress_security_rules.value.protocol == "6" ? [ingress_security_rules.value.port] : []
        content {
          min = tcp_options.value
          max = tcp_options.value
        }
      }
      dynamic "udp_options" {
        for_each = ingress_security_rules.value.protocol == "17" ? [ingress_security_rules.value.port] : []
        content {
          min = udp_options.value
          max = udp_options.value
        }
      }
    }
  }

  ingress_security_rules {
    source      = "0.0.0.0/0"
    description = "Messages that a packet was too big"
    protocol    = "1"
    icmp_options {
      type = 3
      code = 4
    }
  }
}

resource "oci_core_subnet" "network" {
  compartment_id = var.compartment_ocid
  vcn_id         = oci_core_vcn.network.id
  display_name   = "Shruti Call"
  cidr_block     = "10.0.0.0/24"
}

resource "oci_core_instance" "server" {
  compartment_id      = var.compartment_ocid
  display_name        = "Shruti Call"
  availability_domain = try(element(local.suitable, var.data_centre - 1), local.data_centres[0])
  shape               = var.server_type

  # Little memory on purpose. Oracle may take back a free Arm server that uses less than a fifth of it, and all
  # of this needs about 400 MB.
  dynamic "shape_config" {
    for_each = endswith(var.server_type, ".Flex") ? [1] : []
    content {
      ocpus         = 1
      memory_in_gbs = 1
    }
  }

  source_details {
    source_type = "image"
    source_id   = data.oci_core_images.ubuntu.images[0].id
  }

  create_vnic_details {
    subnet_id        = oci_core_subnet.network.id
    assign_public_ip = false
  }

  metadata = merge(
    { user_data = base64encode(local.first_start) },
    var.ssh_key == "" ? {} : { ssh_authorized_keys = var.ssh_key },
  )

  lifecycle {
    # Ubuntu brings out a new image every few weeks. That's no reason to replace a working server.
    ignore_changes = [source_details]
  }

  depends_on = [oci_core_default_route_table.routes, oci_core_default_security_list.firewall]
}

data "oci_core_vnic_attachments" "server" {
  compartment_id = var.compartment_ocid
  instance_id    = oci_core_instance.server.id
}

data "oci_core_private_ips" "server" {
  vnic_id = data.oci_core_vnic_attachments.server.vnic_attachments[0].vnic_id
}

# A reserved address stays the same when the server is replaced, and with it every class link.
resource "oci_core_public_ip" "server" {
  compartment_id = var.compartment_ocid
  display_name   = "Shruti Call"
  lifetime       = "RESERVED"
  private_ip_id  = data.oci_core_private_ips.server.private_ips[0].id
}

output "class_server" {
  value = local.host
}

output "class_server_page" {
  value = "https://${local.host}"
}
