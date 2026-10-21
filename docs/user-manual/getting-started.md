# Getting Started – User Manual

> **Note (2026-10-19):** this page describes screens (Dashboard, menus) of a client application that is not part of
> this repository; its navigation could not be verified. The verified, complete task reference is the
> [user manual](user-manual.md); the [index](../DOCUMENTATION-INDEX.md) explains the status labels.

## Welcome

Welcome to the **Almanara Export Documentation Management System (EDMS)**. This guide will help you set up and start using the system.

## First Steps

### 1. Login

1. Open your browser and go to the application URL.
2. Enter your username and password.
3. Click **Login**.

### 2. Dashboard

After login, you will see the **Dashboard** with:

- Total documents, shipments, and customers
- Recent documents and shipments
- Status breakdowns

### 3. Navigation

The main navigation includes:

| Section | Description |
|---------|-------------|
| **Dashboard** | Overview of system statistics |
| **Customers** | Manage customer data |
| **Products** | Manage product data |
| **Documents** | Create, view, and manage documents |
| **Shipments** | Manage shipments and containers |
| **Email** | Send emails and manage templates |
| **Audit** | View audit logs |
| **Settings** | System configuration |
| **Reports** | View and export reports |

## Creating Your First Document

### Step 1: Create Master Data

Before creating a document, ensure you have:

1. **Customer** → `Customers` → Add Customer
2. **Product** → `Products` → Add Product
3. **Document Type** → `Documents` → Document Types → Add

### Step 2: Configure Document Type

1. Go to **Documents** → **Document Types**
2. Click **Add Document Type**
3. Enter: Code (`CI`), Name (`Commercial Invoice`)
4. Click **Save**

### Step 3: Configure Numbering

1. Go to **Documents** → **Document Numbering**
2. Click **Add Configuration**
3. Select Document Type, enter Prefix, Suffix, Padding
4. Click **Save**

### Step 4: Create Template

1. Go to **Documents** → **Templates**
2. Click **Add Template**
3. Upload Thymeleaf HTML content
4. Click **Save**

### Step 5: Create Document

1. Go to **Documents** → **Generated Documents**
2. Click **Create Document**
3. Enter Document Number, select Document Type
4. Click **Save**

### Step 6: Select Data (Table → Row → Column)

1. Go to the document detail page
2. Click **Edit Selections**
3. Select tables, rows, and columns
4. Click **Save Selections**

### Step 7: Generate Document

1. Click **Generate Document**
2. Select format: `PDF` or `EXCEL`
3. Click **Generate**

### Step 8: Download

1. Click **Download** to save the document

---

[Back to User Manual README](./README.md)
